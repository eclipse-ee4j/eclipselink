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

package org.eclipse.persistence.testing.tests.junit;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.ExclusiveIsolatedClientSession;
import org.eclipse.persistence.internal.sessions.IsolatedClientSession;
import org.eclipse.persistence.sessions.ClientSessionFactory;
import org.eclipse.persistence.sessions.ExclusiveIsolatedClientSessionFactory;
import org.eclipse.persistence.sessions.IsolatedClientSessionFactory;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.ServerSessionFactory;
import org.eclipse.persistence.sessions.SessionBrokerFactory;
import org.eclipse.persistence.sessions.SessionComponentRegistry;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public class SessionComponentRegistryTest {

    private static final AtomicBoolean WRONG_TYPE_INITIALIZED = new AtomicBoolean();
    private static final String CONTEXT_ONLY_CLIENT = "org.eclipse.persistence.testing.contextonly.ContextOnlyClient";

    @AfterEach
    void cleanup() {
        while (SessionComponentRegistry.current() != null) {
            SessionComponentRegistry.exit();
        }
        SessionComponentRegistry.clearGlobal();
    }

    @Test
    void fromPropertiesMissingClassFails() {
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, "org.eclipse.persistence.testing.NoSuchSession3452");
        ValidationException failure = assertThrows(ValidationException.class,
                () -> SessionComponentRegistry.fromProperties(properties, loader()));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
        assertTrue(failure.getMessage().contains("ServerSessionFactory"));
        assertTrue(failure.getMessage().contains("org.eclipse.persistence.testing.NoSuchSession3452"));
        assertEquals(ServerSession.class, new Project(new DatabaseLogin()).createServerSession().getClass());
    }

    @Test
    void fromPropertiesBadTypeFails() {
        assertBadClass(PersistenceUnitProperties.SESSION_SERVER_CLASS, String.class.getName(), "ServerSessionFactory");
        assertBadClass(PersistenceUnitProperties.SESSION_BROKER_CLASS, String.class.getName(), "SessionBrokerFactory");
        assertBadClass(PersistenceUnitProperties.SESSION_CLIENT_CLASS, String.class.getName(), "ClientSessionFactory");
        assertBadClass(PersistenceUnitProperties.SESSION_ISOLATED_CLIENT_CLASS, String.class.getName(),
                "IsolatedClientSessionFactory");
        assertBadClass(PersistenceUnitProperties.SESSION_EXCLUSIVE_ISOLATED_CLIENT_CLASS, String.class.getName(),
                "ExclusiveIsolatedClientSessionFactory");
    }

    @Test
    void fromPropertiesMissingConstructorFails() {
        assertBadClass(PersistenceUnitProperties.SESSION_SERVER_CLASS, NoCtorServerSession.class.getName(),
                "ServerSessionFactory");
        assertBadClass(PersistenceUnitProperties.SESSION_BROKER_CLASS, NoCtorSessionBroker.class.getName(),
                "SessionBrokerFactory");
        assertBadClass(PersistenceUnitProperties.SESSION_CLIENT_CLASS, NoCtorClientSession.class.getName(),
                "ClientSessionFactory");
        assertBadClass(PersistenceUnitProperties.SESSION_ISOLATED_CLIENT_CLASS, NoCtorIsolatedClientSession.class.getName(),
                "IsolatedClientSessionFactory");
        assertBadClass(PersistenceUnitProperties.SESSION_EXCLUSIVE_ISOLATED_CLIENT_CLASS,
                NoCtorExclusiveIsolatedClientSession.class.getName(), "ExclusiveIsolatedClientSessionFactory");
    }

    @Test
    void misspelledKeyDoesNotBind() {
        Map<String, Object> properties = new HashMap<>();
        properties.put("eclipselink.session.servers", RecordingServerSession.class.getName());
        SessionComponentRegistry registry = SessionComponentRegistry.fromProperties(properties, loader());
        Project project = new Project(new DatabaseLogin());
        SessionComponentRegistry.enter(registry);
        try {
            assertEquals(ServerSession.class, project.createServerSession().getClass());
        } finally {
            SessionComponentRegistry.exit();
        }
    }

    @Test
    void serverSessionPropertySelectsSubclassAndDefaultIsHistoric() {
        Project project = new Project(new DatabaseLogin());
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, RecordingServerSession.class.getName());
        SessionComponentRegistry registry = SessionComponentRegistry.fromProperties(properties, loader());
        SessionComponentRegistry.enter(registry);
        try {
            assertEquals(RecordingServerSession.class, project.createServerSession().getClass());
            assertEquals(RecordingServerSession.class, project.createServerSession(1, 2).getClass());
            assertEquals(RecordingServerSession.class, project.createServerSession(1, 2, 3).getClass());
            assertEquals(RecordingServerSession.class,
                    project.createServerSession(new ConnectionPolicy()).getClass());
        } finally {
            SessionComponentRegistry.exit();
        }
        assertEquals(ServerSession.class, project.createServerSession().getClass());
    }

    @Test
    void sessionBrokerPropertySelectsSubclassAndCopyUsesIt() {
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_BROKER_CLASS, RecordingSessionBroker.class.getName());
        SessionComponentRegistry registry = SessionComponentRegistry.fromProperties(properties, loader());
        SessionComponentRegistry.enter(registry);
        try {
            SessionBroker broker = registry.get(SessionBrokerFactory.class).create();
            assertEquals(RecordingSessionBroker.class, broker.getClass());
            SessionBroker copy = ((RecordingSessionBroker) broker).copyForTest();
            assertEquals(RecordingSessionBroker.class, copy.getClass());
            SessionBroker client = broker.acquireClientSessionBroker();
            assertEquals(RecordingSessionBroker.class, client.getClass());
        } finally {
            SessionComponentRegistry.exit();
        }
        assertEquals(SessionBroker.class, SessionComponentRegistry.global().get(SessionBrokerFactory.class).create().getClass());
    }

    @Test
    void isolatedClientPropertySelectsSubclass() {
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_ISOLATED_CLIENT_CLASS,
                RecordingIsolatedClientSession.class.getName());
        SessionComponentRegistry registry = SessionComponentRegistry.fromProperties(properties, loader());
        SessionComponentRegistry.enter(registry);
        try {
            ServerSession isolated = connectedServer(true);
            assertEquals(RecordingIsolatedClientSession.class, isolated.acquireClientSession().getClass());
            ServerSession shared = connectedServer(false);
            assertEquals(ClientSession.class, shared.acquireClientSession().getClass());
        } finally {
            SessionComponentRegistry.exit();
        }
        ServerSession isolatedDefault = connectedServer(true);
        assertEquals(IsolatedClientSession.class, isolatedDefault.acquireClientSession().getClass());
    }

    @Test
    void exclusiveIsolatedClientPropertySelectsSubclass() {
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_EXCLUSIVE_ISOLATED_CLIENT_CLASS,
                RecordingExclusiveIsolatedClientSession.class.getName());
        SessionComponentRegistry registry = SessionComponentRegistry.fromProperties(properties, loader());
        SessionComponentRegistry.enter(registry);
        try {
            ServerSession isolated = connectedServer(true);
            ConnectionPolicy exclusive = (ConnectionPolicy) isolated.getDefaultConnectionPolicy().clone();
            exclusive.setExclusiveMode(ConnectionPolicy.ExclusiveMode.Isolated);
            assertEquals(RecordingExclusiveIsolatedClientSession.class, isolated.acquireClientSession(exclusive).getClass());

            ServerSession shared = connectedServer(false);
            ConnectionPolicy always = (ConnectionPolicy) shared.getDefaultConnectionPolicy().clone();
            always.setExclusiveMode(ConnectionPolicy.ExclusiveMode.Always);
            assertEquals(RecordingExclusiveIsolatedClientSession.class, shared.acquireClientSession(always).getClass());
        } finally {
            SessionComponentRegistry.exit();
        }
        ServerSession isolatedDefault = connectedServer(true);
        ConnectionPolicy exclusive = (ConnectionPolicy) isolatedDefault.getDefaultConnectionPolicy().clone();
        exclusive.setExclusiveMode(ConnectionPolicy.ExclusiveMode.Isolated);
        assertEquals(ExclusiveIsolatedClientSession.class, isolatedDefault.acquireClientSession(exclusive).getClass());
    }

    @Test
    void clientPropertySelectsSubclassOnNonIsolatedProject() {
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        SessionComponentRegistry registry = SessionComponentRegistry.fromProperties(properties, loader());
        SessionComponentRegistry.enter(registry);
        try {
            ServerSession session = connectedServer(false);
            assertEquals(RecordingClientSession.class, session.acquireClientSession().getClass());
        } finally {
            SessionComponentRegistry.exit();
        }
        assertEquals(ClientSession.class, connectedServer(false).acquireClientSession().getClass());
    }

    @Test
    void laterGlobalRegisterIsVisibleOnlyForUnboundRole() {
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, RecordingClientSession.class.getName());
        SessionComponentRegistry unit = SessionComponentRegistry.fromProperties(properties, loader());
        SessionComponentRegistry.global().register(ServerSessionFactory.class, new RecordingServerSessionFactory());
        Project project = new Project(new DatabaseLogin());
        SessionComponentRegistry.enter(unit);
        try {
            assertEquals(RecordingServerSession.class, project.createServerSession().getClass());
            ServerSession session = connectedServer(false);
            assertEquals(RecordingClientSession.class, session.acquireClientSession().getClass());
        } finally {
            SessionComponentRegistry.exit();
        }
        SessionComponentRegistry.clearGlobal();
        SessionComponentRegistry.enter(unit);
        try {
            assertEquals(ServerSession.class, project.createServerSession().getClass());
            ServerSession session = connectedServer(false);
            assertEquals(RecordingClientSession.class, session.acquireClientSession().getClass());
        } finally {
            SessionComponentRegistry.exit();
        }
    }

    @Test
    void forSessionRegisterDoesNotWriteGlobal() {
        ServerSession session = new ServerSession(new Project(new DatabaseLogin()));
        SessionComponentRegistry.forSession(session).register(ServerSessionFactory.class, new RecordingServerSessionFactory());
        Project project = new Project(new DatabaseLogin());
        assertEquals(ServerSession.class, SessionComponentRegistry.global().get(ServerSessionFactory.class).create(project).getClass());
        assertEquals(RecordingServerSession.class,
                SessionComponentRegistry.forSession(session).get(ServerSessionFactory.class).create(project).getClass());
    }

    @Test
    void currentIsNullAfterTopLevelReturnAndThrowBeforeEnter() {
        assertNull(SessionComponentRegistry.current());
        SessionComponentRegistry registry = SessionComponentRegistry.fromProperties(Map.of(), loader());
        SessionComponentRegistry.enter(registry);
        assertSame(registry, SessionComponentRegistry.current());
        SessionComponentRegistry.exit();
        assertNull(SessionComponentRegistry.current());

        boolean entered = false;
        try {
            Map<String, Object> bad = new HashMap<>();
            bad.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, "org.eclipse.persistence.testing.NoSuchSession3452");
            SessionComponentRegistry.fromProperties(bad, loader());
            SessionComponentRegistry.enter(registry);
            entered = true;
            fail("fromProperties should have thrown");
        } catch (ValidationException expected) {
            assertNull(SessionComponentRegistry.current());
        } finally {
            if (entered) {
                SessionComponentRegistry.exit();
            }
        }
        assertNull(SessionComponentRegistry.current());
    }

    @Test
    void nestedEnterExitLeavesCompositeCurrent() {
        SessionComponentRegistry composite = SessionComponentRegistry.fromProperties(Map.of(), loader());
        SessionComponentRegistry member = SessionComponentRegistry.fromProperties(Map.of(), loader());
        SessionComponentRegistry.enter(composite);
        try {
            boolean entered = false;
            try {
                SessionComponentRegistry.enter(member);
                entered = true;
                assertSame(member, SessionComponentRegistry.current());
            } finally {
                if (entered) {
                    SessionComponentRegistry.exit();
                }
            }
            assertSame(composite, SessionComponentRegistry.current());

            entered = false;
            try {
                SessionComponentRegistry.enter(member);
                entered = true;
                throw new IllegalStateException("member throw");
            } catch (IllegalStateException expected) {
                assertSame(member, SessionComponentRegistry.current());
            } finally {
                if (entered) {
                    SessionComponentRegistry.exit();
                }
            }
            assertSame(composite, SessionComponentRegistry.current());
        } finally {
            SessionComponentRegistry.exit();
        }
        assertNull(SessionComponentRegistry.current());

        boolean entered = false;
        try {
            SessionComponentRegistry.enter(member);
            entered = true;
        } finally {
            if (entered) {
                SessionComponentRegistry.exit();
            }
        }
        assertNull(SessionComponentRegistry.current());
    }

    @Test
    void concurrentForSessionGetWhileRegisterAnotherRole() throws InterruptedException {
        ServerSession session = new ServerSession(new Project(new DatabaseLogin()));
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger errors = new AtomicInteger();
        Runnable reader = () -> {
            try {
                start.await();
                for (int i = 0; i < 1000; i++) {
                    SessionComponentRegistry.forSession(session).get(ServerSessionFactory.class);
                }
            } catch (Exception failure) {
                errors.incrementAndGet();
            }
        };
        Thread first = new Thread(reader, "registry-reader-1");
        Thread second = new Thread(reader, "registry-reader-2");
        Thread writer = new Thread(() -> {
            try {
                start.await();
                SessionComponentRegistry.forSession(session).register(ClientSessionFactory.class, (parent, policy, properties) ->
                        new ClientSession(parent, policy, properties));
            } catch (Exception failure) {
                errors.incrementAndGet();
            }
        }, "registry-writer");
        first.start();
        second.start();
        writer.start();
        start.countDown();
        first.join(10000);
        second.join(10000);
        writer.join(10000);
        assertEquals(0, errors.get());
        assertFalse(first.isAlive());
        assertFalse(second.isAlive());
        assertFalse(writer.isAlive());
    }

    @Test
    void defaultsRegisterThrowsAndAssignedSessionStaysOnUnitRegistry() {
        assertThrows(ValidationException.class, () -> SessionComponentRegistry.defaults().register(
                ServerSessionFactory.class, new RecordingServerSessionFactory()));
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, RecordingServerSession.class.getName());
        SessionComponentRegistry unit = SessionComponentRegistry.fromProperties(properties, loader());
        SessionComponentRegistry.enter(unit);
        try {
            ServerSession first = new ServerSession(new Project(new DatabaseLogin()));
            assertSame(unit, SessionComponentRegistry.forSession(first));
            ServerSession assigned = unit.get(ServerSessionFactory.class).create(new Project(new DatabaseLogin()));
            SessionComponentRegistry.attach(assigned, unit);
            assertSame(unit, SessionComponentRegistry.forSession(assigned));
            SessionComponentRegistry.forSession(assigned).register(ClientSessionFactory.class, (parent, policy, map) ->
                    new ClientSession(parent, policy, map));
            assertNotSame(SessionComponentRegistry.global().get(ClientSessionFactory.class),
                    SessionComponentRegistry.forSession(assigned).get(ClientSessionFactory.class));
        } finally {
            SessionComponentRegistry.exit();
        }
    }

    @Test
    void productionSourcesConstructClientsOnlyFromAcquireClientSession() throws IOException {
        Path root = findMainJava();
        assertTrue(Files.isDirectory(root), "src/main/java not found from " + Path.of("").toAbsolutePath());
        List<String> clientHits = new ArrayList<>();
        List<String> isolatedHits = new ArrayList<>();
        List<String> exclusiveHits = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.filter(candidate -> candidate.toString().endsWith(".java")).toList()) {
                String text = Files.readString(path, StandardCharsets.UTF_8);
                String relative = root.relativize(path).toString();
                if (text.contains("new ClientSession(")) {
                    clientHits.add(relative);
                }
                if (text.contains("new IsolatedClientSession(")) {
                    isolatedHits.add(relative);
                }
                if (text.contains("new ExclusiveIsolatedClientSession(")) {
                    exclusiveHits.add(relative);
                }
            }
        }
        assertTrue(clientHits.stream().anyMatch(path -> path.endsWith("DefaultClientSessionFactory.java")),
                clientHits.toString());
        assertTrue(isolatedHits.stream().anyMatch(path -> path.endsWith("DefaultIsolatedClientSessionFactory.java")),
                isolatedHits.toString());
        assertTrue(exclusiveHits.stream().anyMatch(path -> path.endsWith("DefaultExclusiveIsolatedClientSessionFactory.java")),
                exclusiveHits.toString());
        assertFalse(clientHits.stream().anyMatch(path -> path.endsWith("ServerSession.java")));
        assertFalse(isolatedHits.stream().anyMatch(path -> path.endsWith("ServerSession.java")));
        assertFalse(exclusiveHits.stream().anyMatch(path -> path.endsWith("ServerSession.java")));
    }

    @Test
    void createServerSessionRegisterDoesNotAffectOtherSessions() {
        assertNotSame(SessionComponentRegistry.global(), SessionComponentRegistry.sessionConstructionRegistry());
        assertNotSame(SessionComponentRegistry.sessionConstructionRegistry(), SessionComponentRegistry.sessionConstructionRegistry());

        ServerSession first = connectedServer(false);
        SessionComponentRegistry firstRegistry = SessionComponentRegistry.forSession(first);
        assertNotSame(SessionComponentRegistry.global(), firstRegistry);
        assertNotSame(SessionComponentRegistry.defaults(), firstRegistry);
        firstRegistry.register(ClientSessionFactory.class, (parent, policy, properties) ->
                new RecordingClientSession(parent, policy, properties));
        assertEquals(RecordingClientSession.class, first.acquireClientSession().getClass());

        ServerSession second = connectedServer(false);
        assertNotSame(firstRegistry, SessionComponentRegistry.forSession(second));
        assertEquals(ClientSession.class, second.acquireClientSession().getClass());

        ServerSession pooled = (ServerSession) new Project(new DatabaseLogin()).createServerSession(1, 2);
        pooled.getReadConnectionPool().setIsConnected(true);
        assertNotSame(firstRegistry, SessionComponentRegistry.forSession(pooled));
        assertEquals(ClientSession.class, pooled.acquireClientSession().getClass());

        SessionComponentRegistry unit = SessionComponentRegistry.fromProperties(new HashMap<>(), loader());
        SessionComponentRegistry.enter(unit);
        try {
            assertSame(unit, SessionComponentRegistry.sessionConstructionRegistry());
            ServerSession unitServer = connectedServer(false);
            assertSame(unit, SessionComponentRegistry.forSession(unitServer));
            assertEquals(ClientSession.class, unitServer.acquireClientSession().getClass());
        } finally {
            SessionComponentRegistry.exit();
        }

        AbstractSession nativeSession = (AbstractSession) new Project(new DatabaseLogin()).createDatabaseSession();
        SessionComponentRegistry nativeRegistry = SessionComponentRegistry.forSession(nativeSession);
        assertNotSame(SessionComponentRegistry.global(), nativeRegistry);
        assertNotSame(SessionComponentRegistry.defaults(), nativeRegistry);
        nativeRegistry.register(ClientSessionFactory.class, (parent, policy, properties) ->
                new RecordingClientSession(parent, policy, properties));
        assertEquals(ClientSession.class, connectedServer(false).acquireClientSession().getClass());
        assertEquals(ServerSession.class, new Project(new DatabaseLogin()).createServerSession().getClass());
    }

    @Test
    void childInheritsUnboundGlobalRegister() {
        SessionComponentRegistry.global().register(ClientSessionFactory.class, (parent, policy, properties) ->
                new RecordingClientSession(parent, policy, properties));
        ServerSession first = connectedServer(false);
        assertEquals(RecordingClientSession.class, first.acquireClientSession().getClass());
        SessionComponentRegistry.forSession(first).register(ServerSessionFactory.class, new RecordingServerSessionFactory());

        ServerSession second = connectedServer(false);
        assertNotSame(SessionComponentRegistry.forSession(first), SessionComponentRegistry.forSession(second));
        assertEquals(ServerSession.class, second.getClass());
        assertEquals(RecordingClientSession.class, second.acquireClientSession().getClass());
        assertEquals(RecordingServerSession.class, SessionComponentRegistry.forSession(first).get(ServerSessionFactory.class)
                .create(new Project(new DatabaseLogin())).getClass());
        assertEquals(ServerSession.class, new Project(new DatabaseLogin()).createServerSession().getClass());
    }

    @Test
    void clientBindingSurvivesLogout() {
        ServerSession session = connectedServer(false);
        SessionComponentRegistry registry = SessionComponentRegistry.forSession(session);
        registry.register(ClientSessionFactory.class, (parent, policy, properties) ->
                new RecordingClientSession(parent, policy, properties));
        assertEquals(RecordingClientSession.class, session.acquireClientSession().getClass());
        assertSame(registry, SessionComponentRegistry.forSession(session));
        session.logout();
        session.getReadConnectionPool().setIsConnected(true);
        assertSame(registry, SessionComponentRegistry.forSession(session));
        assertEquals(RecordingClientSession.class, session.acquireClientSession().getClass());
        ServerSession other = connectedServer(false);
        assertNotSame(registry, SessionComponentRegistry.forSession(other));
        assertEquals(ClientSession.class, other.acquireClientSession().getClass());
    }

    @Test
    void rejectedClassIsNotInitialized() {
        assertFalse(WRONG_TYPE_INITIALIZED.get());
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, InitializingWrongType.class.getName());
        ValidationException checked = assertThrows(ValidationException.class,
                () -> SessionComponentRegistry.checkClassNames(properties, loader()));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, checked.getErrorCode());
        assertFalse(WRONG_TYPE_INITIALIZED.get());
        ValidationException failure = assertThrows(ValidationException.class,
                () -> SessionComponentRegistry.fromProperties(properties, loader()));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
        assertFalse(WRONG_TYPE_INITIALIZED.get());
        assertEquals(ServerSession.class, new Project(new DatabaseLogin()).createServerSession().getClass());
    }

    @Test
    void reseedOnDefaultsLeavesBuiltinServerSession() {
        ValidationException failure = assertThrows(ValidationException.class,
                () -> SessionComponentRegistry.defaults().reseedSystemProperties());
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
        assertTrue(failure.getMessage().contains("SessionComponentRegistry"), failure.getMessage());
        assertTrue(failure.getMessage().contains("reseedSystemProperties"), failure.getMessage());
        assertTrue(failure.getMessage().contains("defaults"), failure.getMessage());
        assertEquals(ServerSession.class, new Project(new DatabaseLogin()).createServerSession().getClass());
        assertEquals(SessionBroker.class, SessionComponentRegistry.defaults().get(SessionBrokerFactory.class).create().getClass());
        assertEquals(ClientSession.class, connectedServer(false).acquireClientSession().getClass());
        assertEquals(IsolatedClientSession.class, connectedServer(true).acquireClientSession().getClass());
        ServerSession exclusiveServer = connectedServer(false);
        ConnectionPolicy always = (ConnectionPolicy) exclusiveServer.getDefaultConnectionPolicy().clone();
        always.setExclusiveMode(ConnectionPolicy.ExclusiveMode.Always);
        assertEquals(ExclusiveIsolatedClientSession.class, exclusiveServer.acquireClientSession(always).getClass());

        String property = PersistenceUnitProperties.SESSION_CLIENT_CLASS;
        String previous = System.getProperty(property);
        System.setProperty(property, RecordingClientSession.class.getName());
        try {
            SessionComponentRegistry.clearGlobal();
            SessionComponentRegistry.global().reseedSystemProperties();
            assertEquals(RecordingClientSession.class, connectedServer(false).acquireClientSession().getClass());
        } finally {
            if (previous == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, previous);
            }
            SessionComponentRegistry.clearGlobal();
        }
        assertEquals(ClientSession.class, connectedServer(false).acquireClientSession().getClass());
    }

    @Test
    void globalPropertyCannotLoadContextClass() throws Exception {
        Path directory = Files.createTempDirectory("el-context-client");
        URLClassLoader child = null;
        ClassLoader previousLoader = Thread.currentThread().getContextClassLoader();
        String property = PersistenceUnitProperties.SESSION_CLIENT_CLASS;
        String previousProperty = System.getProperty(property);
        try {
            compileContextOnlyClient(directory);
            child = new URLClassLoader(new URL[] {directory.toUri().toURL()}, loader());
            Class<?> compiled = Class.forName(CONTEXT_ONLY_CLIENT, false, child);
            assertTrue(ClientSession.class.isAssignableFrom(compiled));
            assertSame(child, compiled.getClassLoader());
            assertThrows(ClassNotFoundException.class, () -> Class.forName(CONTEXT_ONLY_CLIENT, false, loader()));
            Thread.currentThread().setContextClassLoader(child);
            System.setProperty(property, CONTEXT_ONLY_CLIENT);
            SessionComponentRegistry.clearGlobal();
            ValidationException failure = assertThrows(ValidationException.class,
                    () -> SessionComponentRegistry.global().reseedSystemProperties());
            assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
            assertTrue(failure.getMessage().contains(CONTEXT_ONLY_CLIENT), failure.getMessage());
            System.clearProperty(property);
            ServerSession session = connectedServer(false);
            assertEquals(ClientSession.class, session.acquireClientSession().getClass());
            assertNotSame(child, session.acquireClientSession().getClass().getClassLoader());
        } finally {
            Thread.currentThread().setContextClassLoader(previousLoader);
            if (previousProperty == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, previousProperty);
            }
            SessionComponentRegistry.clearGlobal();
            if (child != null) {
                child.close();
            }
            deleteTree(directory);
        }
    }

    @Test
    void fromPropertiesIgnoresContextClassLoader() throws Exception {
        Path directory = Files.createTempDirectory("el-context-client");
        URLClassLoader child = null;
        ClassLoader previousLoader = Thread.currentThread().getContextClassLoader();
        try {
            compileContextOnlyClient(directory);
            child = new URLClassLoader(new URL[] {directory.toUri().toURL()}, loader());
            Class<?> compiled = Class.forName(CONTEXT_ONLY_CLIENT, false, child);
            assertTrue(ClientSession.class.isAssignableFrom(compiled));
            assertSame(child, compiled.getClassLoader());
            Thread.currentThread().setContextClassLoader(child);
            Map<String, Object> properties = new HashMap<>();
            properties.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, CONTEXT_ONLY_CLIENT);
            ValidationException failure = assertThrows(ValidationException.class,
                    () -> SessionComponentRegistry.fromProperties(properties, loader()));
            assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
            assertTrue(failure.getMessage().contains(CONTEXT_ONLY_CLIENT), failure.getMessage());
            SessionComponentRegistry registry = SessionComponentRegistry.fromProperties(new HashMap<>(), loader());
            SessionComponentRegistry.enter(registry);
            try {
                assertEquals(ClientSession.class, connectedServer(false).acquireClientSession().getClass());
            } finally {
                SessionComponentRegistry.exit();
            }
        } finally {
            Thread.currentThread().setContextClassLoader(previousLoader);
            if (child != null) {
                child.close();
            }
            deleteTree(directory);
        }
    }

    private static void assertBadClass(String property, String className, String role) {
        Map<String, Object> properties = new HashMap<>();
        properties.put(property, className);
        ValidationException failure = assertThrows(ValidationException.class,
                () -> SessionComponentRegistry.fromProperties(properties, loader()));
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, failure.getErrorCode());
        assertTrue(failure.getMessage().contains(role), failure.getMessage());
        assertTrue(failure.getMessage().contains(className), failure.getMessage());
        assertEquals(ServerSession.class, new Project(new DatabaseLogin()).createServerSession().getClass());
    }

    private static ServerSession connectedServer(boolean isolated) {
        Project project = new Project(new DatabaseLogin());
        project.setHasIsolatedClasses(isolated);
        ServerSession session = (ServerSession) project.createServerSession();
        session.getReadConnectionPool().setIsConnected(true);
        return session;
    }

    private static Path findMainJava() {
        Path current = Path.of("").toAbsolutePath();
        for (int depth = 0; depth < 8 && current != null; depth++) {
            Path candidate = current.resolve("src/main/java");
            if (Files.isDirectory(candidate.resolve("org/eclipse/persistence/sessions"))) {
                return candidate;
            }
            current = current.getParent();
        }
        return Path.of("src/main/java");
    }

    private static ClassLoader loader() {
        return SessionComponentRegistryTest.class.getClassLoader();
    }

    private static void compileContextOnlyClient(Path directory) throws IOException {
        Path sourceDir = directory.resolve("org/eclipse/persistence/testing/contextonly");
        Files.createDirectories(sourceDir);
        Path source = sourceDir.resolve("ContextOnlyClient.java");
        String text = """
                package org.eclipse.persistence.testing.contextonly;
                import java.util.Map;
                import org.eclipse.persistence.sessions.server.ClientSession;
                import org.eclipse.persistence.sessions.server.ConnectionPolicy;
                import org.eclipse.persistence.sessions.server.ServerSession;
                public class ContextOnlyClient extends ClientSession {
                    public ContextOnlyClient(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
                        super(parent, connectionPolicy, properties);
                    }
                }
                """;
        Files.writeString(source, text);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler);
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager files = compiler.getStandardFileManager(diagnostics, null, null)) {
            Iterable<? extends JavaFileObject> units = files.getJavaFileObjects(source.toFile());
            List<String> options = List.of("-classpath", System.getProperty("java.class.path"), "-d", directory.toString());
            Boolean compiled = compiler.getTask(null, files, diagnostics, options, null, units).call();
            assertTrue(Boolean.TRUE.equals(compiled), diagnostics.getDiagnostics().toString());
        }
    }

    private static void deleteTree(Path directory) throws IOException {
        if (directory == null || !Files.exists(directory)) {
            return;
        }
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(directory)) {
            paths = walk.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path path : paths) {
            Files.deleteIfExists(path);
        }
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

        public RecordingServerSession(Project project, ConnectionPolicy policy) {
            super(project, policy);
        }
    }

    public static class NoCtorServerSession extends ServerSession {
        public NoCtorServerSession() {
            super();
        }
    }

    public static class RecordingSessionBroker extends SessionBroker {
        public RecordingSessionBroker() {
            super();
        }

        public RecordingSessionBroker(Map sessionNames) {
            super(sessionNames);
        }

        public SessionBroker copyForTest() {
            return copySessionBroker();
        }
    }

    public static class NoCtorSessionBroker extends SessionBroker {
        public NoCtorSessionBroker(String unused) {
            super();
        }
    }

    public static class RecordingClientSession extends ClientSession {
        public RecordingClientSession(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
            super(parent, connectionPolicy, properties);
        }
    }

    public static class NoCtorClientSession extends ClientSession {
        public NoCtorClientSession(ServerSession parent, ConnectionPolicy connectionPolicy) {
            super(parent, connectionPolicy);
        }
    }

    public static class NoCtorIsolatedClientSession extends IsolatedClientSession {
        public NoCtorIsolatedClientSession(ServerSession parent, ConnectionPolicy connectionPolicy) {
            super(parent, connectionPolicy);
        }
    }

    public static class NoCtorExclusiveIsolatedClientSession extends ExclusiveIsolatedClientSession {
        public NoCtorExclusiveIsolatedClientSession(ServerSession parent, ConnectionPolicy connectionPolicy) {
            super(parent, connectionPolicy);
        }
    }

    public static class RecordingIsolatedClientSession extends IsolatedClientSession {
        public RecordingIsolatedClientSession(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
            super(parent, connectionPolicy, properties);
        }
    }

    public static class RecordingExclusiveIsolatedClientSession extends ExclusiveIsolatedClientSession {
        public RecordingExclusiveIsolatedClientSession(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
            super(parent, connectionPolicy, properties);
        }
    }

    public static class InitializingWrongType {
        static {
            WRONG_TYPE_INITIALIZED.set(true);
        }
    }

    private static final class RecordingServerSessionFactory implements ServerSessionFactory {
        @Override
        public ServerSession create(Project project) {
            return new RecordingServerSession(project);
        }

        @Override
        public ServerSession create(Project project, int min, int max) {
            return new RecordingServerSession(project, min, max);
        }

        @Override
        public ServerSession create(Project project, int initial, int min, int max) {
            return new RecordingServerSession(project, initial, min, max);
        }

        @Override
        public ServerSession create(Project project, ConnectionPolicy defaultConnectionPolicy) {
            return new RecordingServerSession(project, defaultConnectionPolicy);
        }
    }
}
