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

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitTransactionType;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.jpa.exceptions.EntityManagerSetupException;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.factories.SessionManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * All generations of a refreshed factory use the same session name, but only the current one may own it in the
 * {@link SessionManager}, no matter when an older one is deployed.
 */
public class RefreshMetadataTest {

    private static final SessionCustomizer FAILING = session -> {
        throw new IllegalStateException("expected");
    };

    private final String name = "refresh-metadata-" + UUID.randomUUID();
    private EntityManagerFactoryImpl factory;

    @BeforeEach
    public void createFactory() {
        factory = newFactory();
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

    @AfterEach
    public void closeFactory() {
        if (factory.isOpen()) {
            factory.close();
        }
    }

    @Test
    public void skippedGenerationIsDeployedBeforeTheCurrentOne() {
        factory.refreshMetadata(null);
        EntityManagerFactoryDelegate skipped = factory.unwrap();
        factory.refreshMetadata(null);

        Session old = deploy(skipped);
        Session current = deploy(factory.unwrap());

        assertNotSame(old, current);
        assertSame(current, registeredSession());
        skipped.close();
        assertSame(current, registeredSession());
    }

    @Test
    public void skippedGenerationIsDeployedAfterTheCurrentOne() {
        EntityManagerFactoryDelegate skipped = factory.unwrap();
        factory.refreshMetadata(null);

        Session current = deploy(factory.unwrap());
        Session old = deploy(skipped);

        assertNotSame(old, current);
        assertSame(current, registeredSession());
        skipped.close();
        assertSame(current, registeredSession());
    }

    @Test
    public void metadataDoesNotExpireDuringTheRegistration() {
        EntityManagerFactoryDelegate old = factory.unwrap();
        SessionManager manager = SessionManager.getManager();
        List<CompletableFuture<Void>> refresh = new ArrayList<>();
        SessionManager slowManager = new SessionManager() {
            @Override
            public void addSession(Session session) {
                if (refresh.isEmpty() && name.equals(session.getName())) {
                    refresh.add(CompletableFuture.runAsync(() -> factory.refreshMetadata(null)));
                    try {
                        // Enough for the refresh if it does not wait for the registration.
                        refresh.get(0).get(2, TimeUnit.SECONDS);
                    } catch (TimeoutException expected) {
                        // It removes the session from the manager afterwards.
                    } catch (InterruptedException | ExecutionException exception) {
                        throw new IllegalStateException(exception);
                    }
                }
                super.addSession(session);
            }
        };
        slowManager.setSessions(manager.getSessions());
        SessionManager.setManager(slowManager);
        try {
            deploy(old);
        } finally {
            SessionManager.setManager(manager);
        }
        refresh.get(0).orTimeout(30, TimeUnit.SECONDS).join();

        assertNotSame(old, factory.unwrap());
        assertSame(deploy(factory.unwrap()), registeredSession());
        old.close();
    }

    @Test
    public void factoryIsDeployedAfterAFailedRefresh() {
        EntityManagerFactoryDelegate delegate = factory.unwrap();
        Throwable failure = assertThrows(RuntimeException.class, () -> factory.refreshMetadata(Map.of(
                PersistenceUnitProperties.DEPLOY_ON_STARTUP, "true",
                PersistenceUnitProperties.SESSION_CUSTOMIZER, FAILING)));
        while (failure.getCause() != null) {
            failure = failure.getCause();
        }
        assertEquals("expected", failure.getMessage());
        assertSame(delegate, factory.unwrap());

        assertSame(deploy(factory.unwrap()), registeredSession());
        factory.close();
        assertNull(registeredSession());
    }

    @Test
    public void failedRefreshKeepsTheMetadataOfAnotherFactory() {
        try (EntityManagerFactoryImpl other = newFactory()) {
            assertSame(factory.unwrap().getSetupImpl(), other.unwrap().getSetupImpl());
            factory.refreshMetadata(null);
            deploy(factory.unwrap());
            assertThrows(RuntimeException.class, () -> other.refreshMetadata(
                    Map.of(PersistenceUnitProperties.DEPLOY_ON_STARTUP, "true", PersistenceUnitProperties.SESSION_CUSTOMIZER, FAILING)));

            // An expired factory state is exchanged for the one that the failed refresh put back.
            assertFalse(factory.unwrap().getSetupImpl().isMetadataExpired());
        }
    }

    @Test
    public void deploymentDoesNotWaitForOtherPersistenceUnits() throws Exception {
        EntityManagerFactoryDelegate delegate = factory.unwrap();
        // Another persistence unit holds this lock while it reads its metadata, which may need this one.
        synchronized (EntityManagerFactoryProvider.emSetupImpls) {
            CompletableFuture.supplyAsync(() -> deploy(delegate)).get(30, TimeUnit.SECONDS);
        }
        assertSame(delegate.getDatabaseSession(), registeredSession());
    }

    @Test
    public void skippedGenerationDoesNotGenerateTheSchemaAfterTheCurrentOne() {
        EntityManagerFactoryDelegate skipped = factory.unwrap();
        factory.refreshMetadata(null);

        assertFalse(deployWithSchemaScript(factory.unwrap(), new StringWriter()).isEmpty());
        assertRefusedWithSchemaScript(skipped);
    }

    @Test
    public void skippedGenerationDoesNotGenerateTheSchemaBeforeTheCurrentOne() {
        EntityManagerFactoryDelegate skipped = factory.unwrap();
        factory.refreshMetadata(null);

        assertRefusedWithSchemaScript(skipped);
        assertFalse(deployWithSchemaScript(factory.unwrap(), new StringWriter()).isEmpty());
        assertSame(factory.unwrap().getDatabaseSession(), registeredSession());
    }

    private static void assertRefusedWithSchemaScript(EntityManagerFactoryDelegate delegate) {
        StringWriter script = new StringWriter();
        Throwable failure = assertThrows(PersistenceException.class, () -> deployWithSchemaScript(delegate, script));
        while (failure.getCause() != null) {
            failure = failure.getCause();
        }
        assertEquals(EntityManagerSetupException.ATTEMPTED_REDEPLOY_WITHOUT_CLOSE,
                assertInstanceOf(EntityManagerSetupException.class, failure).getErrorCode());
        assertEquals("", script.toString());
    }

    /** Schema scripts do not need a database either. */
    private static String deployWithSchemaScript(EntityManagerFactoryDelegate delegate, StringWriter script) {
        delegate.getSetupImpl().setRequiresConnection(false);
        delegate.properties = new HashMap<>(delegate.properties);
        delegate.properties.put(PersistenceUnitProperties.SCHEMA_DATABASE_PRODUCT_NAME, "H2");
        delegate.properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_DROP_AND_CREATE_ACTION);
        delegate.properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_DROP_TARGET, script);
        delegate.properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, script);
        delegate.getDatabaseSession();
        return script.toString();
    }

    /** Validation only does not need a database. It is set late, because it makes a factory deploy at once. */
    private static Session deploy(EntityManagerFactoryDelegate delegate) {
        delegate.properties = new HashMap<>(delegate.properties);
        delegate.properties.put(PersistenceUnitProperties.VALIDATION_ONLY_PROPERTY, "true");
        return delegate.getDatabaseSession();
    }

    private Session registeredSession() {
        return SessionManager.getManager().getSessions().get(name);
    }

    @Entity
    public static class Value {
        @Id
        private int id;
    }
}
