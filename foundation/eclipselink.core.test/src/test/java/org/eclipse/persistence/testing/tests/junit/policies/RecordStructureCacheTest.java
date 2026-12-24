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

import org.eclipse.persistence.descriptors.copying.RecordCopyPolicy;
import org.eclipse.persistence.internal.descriptors.RecordInstantiationPolicy;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/**
 * The structure of a record class is looked up once and must not keep class loaders alive.
 */
public class RecordStructureCacheTest {

    public record Value(String name, int number) {
    }

    public record Contended(String name, int number) {
    }

    @Test
    public void structureIsLookedUpOnce() {
        assertSame(RecordInstantiationPolicy.getRecordComponents(Value.class), RecordInstantiationPolicy.getRecordComponents(Value.class));
        assertSame(RecordInstantiationPolicy.getCanonicalConstructor(Value.class), RecordInstantiationPolicy.getCanonicalConstructor(Value.class));
    }

    @Test
    public void concurrentFirstUse() throws Exception {
        int threads = 16;
        CyclicBarrier start = new CyclicBarrier(threads);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Object>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int number = i;
                Callable<Object> task = () -> {
                    start.await();
                    for (int n = 0; n < 200; n++) {
                        Object created = create(Contended.class, "a", number);
                        assertEquals(new Contended("a", number), created);
                        assertEquals(created, new RecordCopyPolicy().buildClone(created, null));
                    }
                    return RecordInstantiationPolicy.getCanonicalConstructor(Contended.class);
                };
                results.add(executor.submit(task));
            }
            for (Future<Object> result : results) {
                assertSame(RecordInstantiationPolicy.getCanonicalConstructor(Contended.class), result.get());
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void sameNameInTwoClassLoaders() throws Exception {
        Class<? extends Record> other = new CopyingLoader(Value.class.getName()).loadClass(Value.class.getName()).asSubclass(Record.class);
        assertNotSame(Value.class, other);
        assertSame(Value.class, create(Value.class, "a", 1).getClass());
        Object created = create(other, "a", 1);
        assertSame(other, created.getClass());
        assertSame(other, new RecordCopyPolicy().buildClone(created, null).getClass());
    }

    @Test
    public void classLoaderOfTheRecordCanBeCollected() throws Exception {
        assertCollected(useRecordOfAnotherLoader());
    }

    /** EclipseLink in a web application, the record in a class loader of the server. */
    @Test
    public void classLoaderOfEclipseLinkCanBeCollected() throws Exception {
        assertCollected(useEclipseLinkOfAnotherLoader());
    }

    @Test
    public void cloneIsIndependent() {
        RecordInstantiationPolicy<Value> policy = new RecordInstantiationPolicy<>(Value.class);
        RecordInstantiationPolicy<?> clone = (RecordInstantiationPolicy<?>) policy.clone();
        policy.setValues(List.of("a", 1));
        assertNull(clone.buildNewInstance());
        clone.setValues(List.of("b", 2));
        assertEquals(new Value("a", 1), policy.buildNewInstance());
        assertEquals(new Value("b", 2), clone.buildNewInstance());
    }

    @Test
    public void usedPolicyIsSerializable() throws Exception {
        RecordInstantiationPolicy<Value> policy = new RecordInstantiationPolicy<>(Value.class);
        policy.setValues(List.of("a", 1));
        policy.buildNewInstance();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(policy);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            RecordInstantiationPolicy<?> read = (RecordInstantiationPolicy<?>) in.readObject();
            read.setValues(List.of("b", 2));
            assertEquals(new Value("b", 2), read.buildNewInstance());
        }
    }

    /** Descriptors that were serialized before the caches were added must stay readable. */
    @Test
    public void serialVersionIsStable() {
        assertEquals(9176727941921036769L, ObjectStreamClass.lookup(RecordInstantiationPolicy.class).getSerialVersionUID());
    }

    private static WeakReference<ClassLoader> useRecordOfAnotherLoader() throws Exception {
        ClassLoader loader = new CopyingLoader(Value.class.getName());
        Object created = create(loader.loadClass(Value.class.getName()).asSubclass(Record.class), "a", 1);
        new RecordCopyPolicy().buildClone(created, null);
        return new WeakReference<>(loader);
    }

    private static WeakReference<ClassLoader> useEclipseLinkOfAnotherLoader() throws Exception {
        ClassLoader loader = new CopyingLoader("org.eclipse.persistence.internal.descriptors.");
        Class<?> policyClass = loader.loadClass(RecordInstantiationPolicy.class.getName());
        assertSame(loader, policyClass.getClassLoader());
        Object policy = policyClass.getConstructor(Class.class).newInstance(Value.class);
        policyClass.getMethod("setValues", List.class).invoke(policy, List.of("a", 1));
        assertEquals(new Value("a", 1), policyClass.getMethod("buildNewInstance").invoke(policy));
        return new WeakReference<>(loader);
    }

    private static void assertCollected(WeakReference<ClassLoader> loader) throws InterruptedException {
        for (int i = 0; i < 50 && loader.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }
        assertNull("The class loader is still reachable", loader.get());
    }

    private static <T extends Record> Object create(Class<T> recordClass, Object... values) {
        RecordInstantiationPolicy<T> policy = new RecordInstantiationPolicy<>(recordClass);
        policy.setValues(List.of(values));
        return policy.buildNewInstance();
    }

    /** Defines its own copy of the classes whose name starts with the prefix. */
    private static final class CopyingLoader extends ClassLoader {

        private final String prefix;

        private CopyingLoader(String prefix) {
            super(RecordStructureCacheTest.class.getClassLoader());
            this.prefix = prefix;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith(prefix)) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    return loaded;
                }
                try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                    byte[] bytes = in.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        }
    }
}
