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
package org.eclipse.persistence.internal.jpa;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.Metamodel;
import jakarta.persistence.metamodel.SingularAttribute;
import jakarta.persistence.metamodel.StaticMetamodel;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metamodel.MetamodelImpl;
import org.eclipse.persistence.internal.jpa.metamodel.TypeImpl;
import org.eclipse.persistence.internal.jpa.metamodel.proxy.SingularAttributeProxyImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Factories of one persistence unit share an {@link EntityManagerSetupImpl} and its metamodel, which is completed when it is
 * first used.
 */
public class EntityManagerSetupImplParallelMetamodelTest {

    private final String name = "parallel-metamodel-" + UUID.randomUUID();

    private EntityManagerFactoryImpl first;
    private EntityManagerFactoryImpl second;

    @BeforeEach
    public void createFactories() {
        ParallelMetamodelValue_.id = null;
        ParallelMetamodelValue_.text = null;
        ParallelMetamodelValue_.class_ = null;
        first = newFactory(name, ParallelMetamodelValue.class);
        second = newFactory(name, ParallelMetamodelValue.class);
        assertSame(first.unwrap().getSetupImpl(), second.unwrap().getSetupImpl());
        deploy(first);
        deploy(second);
    }

    @AfterEach
    public void closeFactories() {
        first.close();
        second.close();
    }

    /** The second factory asks for the metamodel while the first one is adding the attributes to the types. */
    @Test
    public void typesAreComplete() throws Exception {
        FutureTask<String> other = new FutureTask<>(() -> {
            EntityType<ParallelMetamodelValue> type = second.getMetamodel().entity(ParallelMetamodelValue.class);
            return type.getAttributes().stream().map(Attribute::getName).sorted().collect(Collectors.joining(","))
                    + " id " + type.getId(int.class).getName();
        });
        Metamodel metamodel = new MetamodelImpl(first.unwrap().getSetupImpl()) {
            private boolean started;

            @Override
            public <X> TypeImpl<X> getType(Class<X> javaClass) {
                if (!started) {
                    started = true;
                    startAndWait(other);
                }
                return super.getType(javaClass);
            }
        };
        first.setMetamodel(metamodel);

        assertSame(metamodel, first.getMetamodel());

        assertEquals("id,text id id", other.get(30, TimeUnit.SECONDS));
        assertSame(metamodel, second.getMetamodel());
    }

    /** The second factory asks for the metamodel while the first one is filling the canonical metamodel classes. */
    @Test
    public void canonicalMetamodelIsComplete() throws Exception {
        FutureTask<List<Object>> other = new FutureTask<>(() -> {
            second.getMetamodel();
            return List.of(ParallelMetamodelValue_.id, ParallelMetamodelValue_.text, ParallelMetamodelValue_.class_);
        });
        Metamodel metamodel = new MetamodelImpl(first.unwrap().getSetupImpl()) {
            private boolean started;

            @Override
            public Set<AbstractSession> getCanonicalNameSessions(String managedClassName) {
                if (!started) {
                    started = true;
                    startAndWait(other);
                }
                return super.getCanonicalNameSessions(managedClassName);
            }
        };
        ParallelMetamodelValue_.id = null;
        ParallelMetamodelValue_.text = null;
        ParallelMetamodelValue_.class_ = null;
        first.setMetamodel(metamodel);

        first.getMetamodel();

        EntityType<ParallelMetamodelValue> type = metamodel.entity(ParallelMetamodelValue.class);
        assertEquals(List.of(type.getAttribute("id"), type.getAttribute("text"), type), other.get(30, TimeUnit.SECONDS));
    }

    /** Another thread that finds the attribute in the field expects that a proxy it got from there before works. */
    @Test
    public void proxyIsCompletedBeforeItIsReplaced() {
        AtomicReference<Object> replaced = new AtomicReference<>();
        SingularAttributeProxyImpl<ParallelMetamodelValue, String> proxy = new SingularAttributeProxyImpl<>() {
            @Override
            public synchronized void setAttribute(Attribute<ParallelMetamodelValue, String> attribute) {
                replaced.set(ParallelMetamodelValue_.text);
                super.setAttribute(attribute);
            }
        };
        ParallelMetamodelValue_.text = proxy;
        first.setMetamodel(null);

        Metamodel metamodel = first.getMetamodel();

        assertNotNull(replaced.get());
        assertSame(proxy, replaced.get());
        assertSame(metamodel.entity(ParallelMetamodelValue.class).getAttribute("text"), ParallelMetamodelValue_.text);
        assertSame(ParallelMetamodelValue_.text, proxy.getAttributeInternal());
    }

    /**
     * The static initializer of a mapped superclass asks for the metamodel while another thread is completing it. Without an
     * entity in the unit, the class is initialized only by the metamodel. This works only once per JVM, because a static
     * initializer runs only once.
     */
    @Test
    public void staticInitializerAsksForTheMetamodel() throws Exception {
        String unit = name + "-superclass";
        EntityManagerFactoryImpl waiting = newFactory(unit, ParallelMetamodelSuperclass.class);
        EntityManagerFactoryImpl asking = newFactory(unit, ParallelMetamodelSuperclass.class);
        FutureTask<Metamodel> other = new FutureTask<>(() -> {
            deploy(waiting);
            return waiting.getMetamodel();
        });
        AtomicReference<Metamodel> found = new AtomicReference<>();
        ParallelMetamodelInitializer.action = () -> {
            startAndWait(other, thread -> Stream.of(thread.getStackTrace())
                    .anyMatch(frame -> frame.getClassName().equals(TypeImpl.class.getName()) && frame.getMethodName().equals("getJavaType")));
            deploy(asking);
            found.set(asking.getMetamodel());
        };
        FutureTask<Object> initialization = new FutureTask<>(ParallelMetamodelSubclass::new);
        Thread thread = new Thread(initialization, "static initializer");
        thread.setDaemon(true);
        thread.start();

        initialization.get(30, TimeUnit.SECONDS);
        assertNotNull(found.get());
        assertSame(found.get(), other.get(30, TimeUnit.SECONDS));

        // Not after a failure, a thread that hangs can hold the locks of the factories
        waiting.close();
        asking.close();
    }

    private static void startAndWait(FutureTask<?> task) {
        startAndWait(task, thread -> thread.getState() == Thread.State.BLOCKED && isInMetamodelInitialization(thread));
    }

    /** Runs the task in another thread, until it ends or has to wait for this thread. */
    private static void startAndWait(FutureTask<?> task, Predicate<Thread> isWaiting) {
        Thread thread = new Thread(task, "second factory");
        thread.setDaemon(true);
        thread.start();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (thread.getState() != Thread.State.TERMINATED && !isWaiting.test(thread)) {
            if (System.nanoTime() > end) {
                throw new IllegalStateException("The second factory neither ended nor waited: " + thread.getState());
            }
            Thread.onSpinWait();
        }
    }

    private static boolean isInMetamodelInitialization(Thread thread) {
        StackTraceElement[] stack = thread.getStackTrace();
        return stack.length > 0 && stack[0].getClassName().equals(MetamodelImpl.class.getName());
    }

    private static EntityManagerFactoryImpl newFactory(String name, Class<?> managedClass) {
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName(name);
        info.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        info.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        info.setClassLoader(managedClass.getClassLoader());
        info.setNewTempClassLoader(managedClass.getClassLoader());
        info.setPersistenceUnitRootUrl(managedClass.getProtectionDomain().getCodeSource().getLocation());
        info.setManagedClassNames(List.of(managedClass.getName()));
        info.setExcludeUnlistedClasses(true);
        info.setProperties(new Properties());
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info);
        properties.put(PersistenceUnitProperties.SESSION_NAME, name);
        properties.put(PersistenceUnitProperties.WEAVING, "false");
        return (EntityManagerFactoryImpl) Persistence.createEntityManagerFactory(name, properties);
    }

    /** Validation only does not need a database. It is set late, because it makes a factory deploy at once. */
    private static void deploy(EntityManagerFactoryImpl factory) {
        EntityManagerFactoryDelegate delegate = factory.unwrap();
        delegate.properties = new HashMap<>(delegate.properties);
        delegate.properties.put(PersistenceUnitProperties.VALIDATION_ONLY_PROPERTY, "true");
        delegate.getDatabaseSession();
    }
}

@Entity
class ParallelMetamodelValue {
    @Id
    int id;
    String text;
}

@StaticMetamodel(ParallelMetamodelValue.class)
abstract class ParallelMetamodelValue_ {
    static volatile SingularAttribute<ParallelMetamodelValue, Integer> id;
    static volatile SingularAttribute<ParallelMetamodelValue, String> text;
    static volatile EntityType<ParallelMetamodelValue> class_;
}

/** Not in the mapped superclass itself, because the test sets the action before that class is initialized. */
class ParallelMetamodelInitializer {
    static volatile Runnable action = () -> { };
}

@MappedSuperclass
class ParallelMetamodelSuperclass {
    static {
        ParallelMetamodelInitializer.action.run();
    }

    @Id
    int id;
}

/** Not in the persistence unit. */
class ParallelMetamodelSubclass extends ParallelMetamodelSuperclass {
}
