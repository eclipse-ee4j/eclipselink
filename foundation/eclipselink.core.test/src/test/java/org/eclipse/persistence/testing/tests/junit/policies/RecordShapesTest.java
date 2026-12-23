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

package org.eclipse.persistence.testing.tests.junit.policies;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.descriptors.copying.RecordCopyPolicy;
import org.eclipse.persistence.internal.descriptors.ObjectBuilder;
import org.eclipse.persistence.internal.descriptors.RecordInstantiationPolicy;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.DirectToFieldMapping;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.Test;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Creates and clones records of every shape through {@link RecordInstantiationPolicy} and {@link RecordCopyPolicy}.
 */
public class RecordShapesTest {

    public record Empty() {
    }

    public record One(String value) {
    }

    public record Primitives(boolean z, byte b, char c, short s, int i, long l, float f, double d) {
    }

    public record SameTypes(String second, String first, String third) {
    }

    public record Generic<T extends Comparable<T>>(T value, List<? super T> list) {
    }

    public record Arrays2(byte[] bytes, String[][] names) {
    }

    /** The other constructors have the same number of parameters or fewer. */
    public record Constructors(String name, long number) {
        public Constructors(long number, String name) {
            this("wrong", number);
        }

        public Constructors(String name, int number) {
            this("wrong", (long) number);
        }

        public Constructors() {
            this("wrong", -1L);
        }
    }

    public record Normalized(String name) {
        public Normalized {
            name = name == null ? "none" : name.trim();
        }
    }

    public record Accessor(String name) {
        @Override
        public String name() {
            return name + "!";
        }
    }

    public record Validated(int from, int to) {
        static boolean broken;

        public Validated {
            if (from > to || broken) {
                throw new IllegalArgumentException(from + " > " + to);
            }
        }
    }

    public record BadAccessor(String name) {
        @Override
        public String name() {
            throw new IllegalStateException("no name");
        }
    }

    record PackagePrivate(String name) {
    }

    private record Private(String name) {
    }

    @Test
    public void noComponents() {
        assertCreatedAndCloned(new Empty());
    }

    @Test
    public void oneComponent() {
        assertCreatedAndCloned(new One("a"), "a");
        assertCreatedAndCloned(new One(null), (Object) null);
    }

    @Test
    public void everyPrimitiveType() {
        assertCreatedAndCloned(new Primitives(true, (byte) 1, 'c', (short) 2, 3, 4L, 5.5F, 6.5),
                true, (byte) 1, 'c', (short) 2, 3, 4L, 5.5F, 6.5);
    }

    @Test
    public void primitivesAreWidened() {
        assertEquals(new Constructors("a", 7L), create(Constructors.class, "a", 7));
    }

    @Test
    public void nullForPrimitive() {
        assertThrows(IllegalArgumentException.class, () -> create(Validated.class, 1, null));
    }

    @Test
    public void wrongNumberOrTypeOfValues() {
        assertThrows(IllegalArgumentException.class, () -> create(One.class));
        assertThrows(IllegalArgumentException.class, () -> create(One.class, "a", "b"));
        assertThrows(IllegalArgumentException.class, () -> create(One.class, 1));
    }

    @Test
    public void componentsOfTheSameTypeKeepTheirOrder() {
        assertCreatedAndCloned(new SameTypes("2", "1", "3"), "2", "1", "3");
    }

    @Test
    public void genericComponents() {
        List<Object> list = List.of("x");
        assertCreatedAndCloned(new Generic<>("a", list), "a", list);
    }

    @Test
    public void arrayComponents() {
        byte[] bytes = {1, 2};
        String[][] names = {{"a"}, {}};
        Arrays2 created = create(Arrays2.class, bytes, names);
        assertSame(bytes, created.bytes());
        assertSame(names, created.names());
        assertArrayEquals(bytes, copy(created).bytes());
        assertArrayEquals(names, copy(created).names());
    }

    @Test
    public void onlyTheCanonicalConstructorIsUsed() {
        assertCreatedAndCloned(new Constructors("a", 7L), "a", 7L);
    }

    @Test
    public void constructorNormalizes() {
        assertEquals("a", create(Normalized.class, " a ").name());
        assertEquals("none", create(Normalized.class, (Object) null).name());
        assertEquals("a", copy(new Normalized(" a ")).name());
    }

    @Test
    public void cloneReadsTheAccessor() {
        assertEquals("a!", create(Accessor.class, "a").name());
        assertEquals("a!!", copy(new Accessor("a")).name());
    }

    @Test
    public void constructorThrowsOnCreate() {
        assertFailure("New Record creation failed: ", IllegalArgumentException.class, "2 > 1", () -> create(Validated.class, 2, 1));
        // The failure must not affect later calls.
        assertCreatedAndCloned(new Validated(1, 2), 1, 2);
    }

    @Test
    public void constructorThrowsOnClone() {
        Validated template = new Validated(1, 2);
        Validated.broken = true;
        try {
            assertFailure("Record clone failed: ", IllegalArgumentException.class, "1 > 2", () -> copy(template));
        } finally {
            Validated.broken = false;
        }
        assertEquals(template, copy(template));
    }

    @Test
    public void accessorThrowsOnClone() {
        assertFailure("Record clone failed: ", IllegalStateException.class, "no name", () -> copy(create(BadAccessor.class, "a")));
    }

    @Test
    public void recordsThatAreNotPublicAreRefused() {
        for (Record template : List.of(new PackagePrivate("a"), new Private("a"))) {
            RuntimeException create = assertThrows(RuntimeException.class, () -> create(template.getClass(), "a"));
            assertEquals(IllegalAccessException.class, create.getCause().getClass());
            assertTrue(create.getMessage(), create.getMessage().startsWith("New Record creation failed: "));
            RuntimeException clone = assertThrows(RuntimeException.class, () -> copy(template));
            assertEquals(IllegalAccessException.class, clone.getCause().getClass());
            assertTrue(clone.getMessage(), clone.getMessage().startsWith("Record clone failed: "));
        }
    }

    @Test
    public void valuesAreUsedOnce() {
        RecordInstantiationPolicy<Validated> policy = new RecordInstantiationPolicy<>(Validated.class);
        assertNull(policy.buildNewInstance());
        policy.setValues(List.of(1, 2));
        assertEquals(new Validated(1, 2), policy.buildNewInstance());
        assertNull(policy.buildNewInstance());
        policy.setValues(List.of(2, 1));
        assertThrows(RuntimeException.class, policy::buildNewInstance);
        assertNull(policy.buildNewInstance());
    }

    /** A record built over a cached one: mapped components come from the row, the others from the cached record. */
    @Test
    public void componentsWithoutMappingComeFromTheCachedRecord() {
        ClassDescriptor descriptor = descriptor(SameTypes.class);
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        DatabaseRecord row = new DatabaseRecord();
        row.put(new DatabaseField("FIRST"), "row");
        List<DatabaseMapping> mappings = List.of(mapping("first", "FIRST"));
        ObjectBuilder builder = descriptor.getObjectBuilder();

        assertEquals(new SameTypes("c2", "row", "c3"),
                builder.buildNewRecordInstance(recordClass(SameTypes.class), mappings, row, session, new SameTypes("c2", "c1", "c3"), null));
        assertEquals(new SameTypes(null, "row", null),
                builder.buildNewRecordInstance(recordClass(SameTypes.class), mappings, row, session));
    }

    @Test
    public void customInstantiationPolicyIsUsed() {
        ClassDescriptor descriptor = descriptor(One.class);
        descriptor.setInstantiationPolicy(new RecordInstantiationPolicy<>(One.class) {
            private List<?> values;

            @Override
            public void setValues(List<?> values) {
                this.values = values;
            }

            @Override
            public Object buildNewInstance() {
                return new One("custom " + values.get(0));
            }
        });
        DatabaseRecord row = new DatabaseRecord();
        row.put(new DatabaseField("VALUE"), "row");
        assertEquals(new One("custom row"), descriptor.getObjectBuilder().buildNewRecordInstance(recordClass(One.class),
                List.of(mapping("value", "VALUE")), row, new DatabaseSessionImpl(new DatabaseLogin())));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Class<Record> recordClass(Class<? extends Record> recordClass) {
        return (Class) recordClass;
    }

    private static <T extends Record> ClassDescriptor descriptor(Class<T> recordClass) {
        ClassDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(recordClass);
        descriptor.setInstantiationPolicy(new RecordInstantiationPolicy<>(recordClass));
        return descriptor;
    }

    private static DatabaseMapping mapping(String attribute, String field) {
        DirectToFieldMapping mapping = new DirectToFieldMapping();
        mapping.setAttributeName(attribute);
        mapping.setField(new DatabaseField(field));
        return mapping;
    }

    private static <T extends Record> void assertCreatedAndCloned(T expected, Object... values) {
        @SuppressWarnings("unchecked")
        Class<T> recordClass = (Class<T>) expected.getClass();
        // Twice, so that the second call finds the structure of the record in the cache.
        for (int i = 0; i < 2; i++) {
            assertEquals(expected, create(recordClass, values));
            T clone = copy(expected);
            assertEquals(expected, clone);
            assertNotSame(expected, clone);
        }
    }

    private static void assertFailure(String prefix, Class<? extends Exception> type, String message, Supplier<?> call) {
        RuntimeException failure = assertThrows(RuntimeException.class, call::get);
        assertTrue(failure.getMessage(), failure.getMessage().startsWith(prefix));
        assertEquals(InvocationTargetException.class, failure.getCause().getClass());
        Throwable cause = failure.getCause().getCause();
        assertNotNull(cause);
        assertEquals(type, cause.getClass());
        assertEquals(message, cause.getMessage());
    }

    private static <T extends Record> T create(Class<T> recordClass, Object... values) {
        RecordInstantiationPolicy<T> policy = new RecordInstantiationPolicy<>(recordClass);
        policy.setValues(new ArrayList<>(Arrays.asList(values)));
        return recordClass.cast(policy.buildNewInstance());
    }

    @SuppressWarnings("unchecked")
    private static <T extends Record> T copy(T template) {
        return (T) new RecordCopyPolicy().buildClone(template, null);
    }
}
