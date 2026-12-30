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
import java.util.Map;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.ServerSessionFactory;
import org.eclipse.persistence.sessions.SessionBrokerFactory;
import org.eclipse.persistence.sessions.SessionComponentRegistry;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityManagerSetupImplSessionClassTest {

    @AfterEach
    void cleanup() {
        while (SessionComponentRegistry.current() != null) {
            SessionComponentRegistry.exit();
        }
        SessionComponentRegistry.clearGlobal();
    }

    @Test
    void createRegistryDefaultUsesHistoricServerSession() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("default-class", "default-class");
        SessionComponentRegistry registry = setup.createRegistry(new HashMap<>(), getClass().getClassLoader());
        ServerSession session = registry.get(ServerSessionFactory.class).create(new Project(new DatabaseLogin()));
        assertEquals(ServerSession.class, session.getClass());
        assertEquals(SessionBroker.class, registry.get(SessionBrokerFactory.class).create().getClass());
    }

    @Test
    void createRegistrySelectsServerSessionSubclass() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("session-class", "session-class");
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, RecordingServerSession.class.getName());
        SessionComponentRegistry registry = setup.createRegistry(properties, getClass().getClassLoader());
        SessionComponentRegistry.enter(registry);
        try {
            ServerSession session = registry.get(ServerSessionFactory.class).create(new Project(new DatabaseLogin()));
            assertEquals(RecordingServerSession.class, session.getClass());
            SessionComponentRegistry.attach(session, registry);
            assertSame(registry, SessionComponentRegistry.forSession(session));
        } finally {
            SessionComponentRegistry.exit();
        }
    }

    @Test
    void createRegistrySelectsSessionBrokerSubclass() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("broker-class", "broker-class");
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_BROKER_CLASS, RecordingSessionBroker.class.getName());
        SessionComponentRegistry registry = setup.createRegistry(properties, getClass().getClassLoader());
        SessionBroker broker = registry.get(SessionBrokerFactory.class).create();
        assertEquals(RecordingSessionBroker.class, broker.getClass());
    }

    @Test
    void createRegistryBadClassThrows() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("bad-class", "bad-class");
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, "java.lang.String");
        ValidationException failure = assertThrows(ValidationException.class,
                () -> setup.createRegistry(properties, getClass().getClassLoader()));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
        assertTrue(failure.getMessage().contains("ServerSessionFactory"));
        assertTrue(failure.getMessage().contains("java.lang.String"));
    }

    @Test
    void createRegistryMissingClassThrows() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("missing-class", "missing-class");
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, "org.eclipse.persistence.testing.NoSuchSession3452");
        ValidationException failure = assertThrows(ValidationException.class,
                () -> setup.createRegistry(properties, getClass().getClassLoader()));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
        assertTrue(failure.getMessage().contains("org.eclipse.persistence.testing.NoSuchSession3452"));
    }

    @Test
    void createRegistryMissingConstructorThrows() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("no-ctor", "no-ctor");
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, NoCtorServerSession.class.getName());
        ValidationException failure = assertThrows(ValidationException.class,
                () -> setup.createRegistry(properties, getClass().getClassLoader()));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
        assertTrue(failure.getMessage().contains(NoCtorServerSession.class.getName()));
    }

    @Test
    void misspelledKeyDoesNotBind() {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("misspelled", "misspelled");
        Map<String, Object> properties = new HashMap<>();
        properties.put("eclipselink.session.servers", RecordingServerSession.class.getName());
        SessionComponentRegistry registry = setup.createRegistry(properties, getClass().getClassLoader());
        ServerSession session = registry.get(ServerSessionFactory.class).create(new Project(new DatabaseLogin()));
        assertEquals(ServerSession.class, session.getClass());
    }

    public static class RecordingServerSession extends ServerSession {
        public RecordingServerSession(Project project) {
            super(project);
        }

        public RecordingServerSession(Project project, int min, int max) {
            super(project, min, max);
        }

        public RecordingServerSession(Project project, int initial, int min, int max) {
            super(project, initial, min, max);
        }

        public RecordingServerSession(Project project, org.eclipse.persistence.sessions.server.ConnectionPolicy policy) {
            super(project, policy);
        }
    }

    public static class RecordingSessionBroker extends SessionBroker {
        public RecordingSessionBroker() {
            super();
        }

        public RecordingSessionBroker(Map sessionNames) {
            super(sessionNames);
        }
    }

    public static class NoCtorServerSession extends ServerSession {
        public NoCtorServerSession() {
            super();
        }
    }
}
