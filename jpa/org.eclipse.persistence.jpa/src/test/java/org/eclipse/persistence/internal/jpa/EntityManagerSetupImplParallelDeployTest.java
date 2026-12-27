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

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceUnitTransactionType;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProcessor;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProject;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.sessions.Session;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Factories of one persistence unit share an {@link EntityManagerSetupImpl}, which is deployed when they are first used.
 */
public class EntityManagerSetupImplParallelDeployTest {

    private final String name = "parallel-deploy-" + UUID.randomUUID();

    /**
     * The second factory deploys the persistence unit while the first one is still looking at the metadata processor,
     * which the deployment disposes of.
     */
    @Test
    public void anotherFactoryDeploysWhileTheProcessorIsRead() throws Exception {
        try (EntityManagerFactoryImpl first = newFactory(); EntityManagerFactoryImpl second = newFactory()) {
            EntityManagerSetupImpl setup = first.unwrap().getSetupImpl();
            assertSame(setup, second.unwrap().getSetupImpl());

            Field field = EntityManagerSetupImpl.class.getDeclaredField("processor");
            field.setAccessible(true);
            MetadataProcessor processor = (MetadataProcessor) field.get(setup);
            assertNotNull(processor);
            AtomicReference<Session> deployedBySecond = new AtomicReference<>();
            field.set(setup, new MetadataProcessor() {
                @Override
                public MetadataProject getProject() {
                    if (deployedBySecond.get() == null) {
                        try {
                            field.set(setup, processor);
                            deployedBySecond.set(CompletableFuture.supplyAsync(() -> deploy(second)).get(30, TimeUnit.SECONDS));
                            assertNull(field.get(setup));
                        } catch (Exception exception) {
                            throw new IllegalStateException(exception);
                        }
                    }
                    return processor.getProject();
                }
            });

            Session deployedByFirst = deploy(first);

            assertNotNull(deployedBySecond.get());
            assertSame(deployedBySecond.get(), deployedByFirst);
            assertTrue(setup.isDeployed());
        }
    }

    private EntityManagerFactoryImpl newFactory() {
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName(name);
        info.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        info.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        info.setClassLoader(Value.class.getClassLoader());
        info.setNewTempClassLoader(Value.class.getClassLoader());
        info.setPersistenceUnitRootUrl(Value.class.getProtectionDomain().getCodeSource().getLocation());
        info.setManagedClassNames(List.of(Value.class.getName()));
        info.setExcludeUnlistedClasses(true);
        info.setProperties(new Properties());
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info);
        properties.put(PersistenceUnitProperties.SESSION_NAME, name);
        properties.put(PersistenceUnitProperties.WEAVING, "false");
        return (EntityManagerFactoryImpl) Persistence.createEntityManagerFactory(name, properties);
    }

    /** Validation only does not need a database. It is set late, because it makes a factory deploy at once. */
    private static Session deploy(EntityManagerFactoryImpl factory) {
        EntityManagerFactoryDelegate delegate = factory.unwrap();
        delegate.properties = new HashMap<>(delegate.properties);
        delegate.properties.put(PersistenceUnitProperties.VALIDATION_ONLY_PROPERTY, "true");
        return delegate.getDatabaseSession();
    }

    @Entity
    public static class Value {
        @Id
        private int id;
    }
}
