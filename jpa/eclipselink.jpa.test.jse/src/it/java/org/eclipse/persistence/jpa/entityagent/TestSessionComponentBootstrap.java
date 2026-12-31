/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.entityagent;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceUnitTransactionType;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.Test;

public class TestSessionComponentBootstrap {
    public static class A extends ClientSession {
        public A(ServerSession server, ConnectionPolicy policy, Map properties) {
            super(server, policy, properties);
        }
    }

    public static class B extends ClientSession {
        public B(ServerSession server, ConnectionPolicy policy, Map properties) {
            super(server, policy, properties);
        }
    }

    public static class Special extends ServerSession {
        public Special(Project project) {
            super(project);
        }

        public Special(Project project, int min, int max) {
            super(project, min, max);
        }

        public Special(Project project, int initial, int min, int max) {
            super(project, initial, min, max);
        }

        public Special(Project project, ConnectionPolicy policy) {
            super(project, policy);
        }
    }

    @Test
    public void explicitPersistenceUnitInfoClientIsNotReused() {
        assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, pairCode("diff", B.class.getName(), false, true));
    }

    @Test
    public void invalidPersistenceUnitInfoClientFailsClosed() {
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, pairCode("bad", String.class.getName(), false, true));
    }

    @Test
    public void automaticNameUsesTheRequestedClient() {
        assertEquals("separate/" + B.class.getName(), pair("auto", B.class.getName(), false, false));
    }

    @Test
    public void explicitOverrideOfAnotherClientIsRejected() {
        assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING,
                pairCode("over", B.class.getName(), true, true));
    }

    @Test
    public void matchingExplicitClientIsShared() {
        assertEquals("shared/" + A.class.getName(), pair("same", A.class.getName(), false, true));
    }

    @Test
    public void changedTransformerHandoffIsRejected() {
        assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, handoffCode("take2", B.class.getName()));
    }

    @Test
    public void invalidTransformerHandoffFailsClosed() {
        assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, handoffCode("take3", String.class.getName()));
    }

    @Test
    public void sameTransformerHandoffKeepsTheClient() {
        assertEquals(A.class.getName(), handoff("take1", A.class.getName()));
    }

    @Test
    public void refreshBeforeFirstUseKeepsTheServerClass() {
        assertEquals(Special.class.getName(), refresh(false));
    }

    @Test
    public void refreshAfterFirstUseKeepsTheServerClass() {
        assertEquals(Special.class.getName(), refresh(true));
    }

    @Test
    public void inheritedMemberClientIsNotTheOpenFactory() throws Exception {
        Path jar = memberJar(false);
        try {
            assertEquals(B.class.getName(), memberClient(openComposite("alone", B.class.getName(), true, false, jar)));
            assertEquals(B.class.getName(), compositePair("direct", false, false, B.class.getName(), jar));
            assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING,
                    compositeCode("direct-share", false, true, B.class.getName(), jar));
            assertEquals(B.class.getName(), compositePair("auto", true, false, B.class.getName(), jar));
            assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING,
                    compositeCode("share", true, true, B.class.getName(), jar));
            assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS,
                    compositeCode("bad", true, false, String.class.getName(), jar));
        } finally {
            Files.deleteIfExists(jar);
        }
    }

    @Test
    public void declaredMemberXmlSurvivesRefresh() throws Exception {
        Path jar = memberJar(true);
        try {
            assertEquals(A.class.getName(), secondAfterRefresh("xml-open", jar, false));
            assertEquals(A.class.getName(), secondAfterRefresh("xml-refresh", jar, true));
        } finally {
            Files.deleteIfExists(jar);
        }
    }

    @Test
    public void anotherLoaderGetsItsOwnClient() throws Exception {
        Path dir = Files.createTempDirectory("app-client");
        compileAppClient(dir);
        URL[] urls = { dir.toUri().toURL() };
        try {
            assertEquals("B", loaderPair("gen", urls, false, true));
            assertEquals(ValidationException.INCOMPATIBLE_SESSION_COMPONENT_SHARING, loaderCode("exp", urls, true, true));
            assertEquals(ValidationException.INVALID_SESSION_COMPONENT_CLASS, loaderCode("miss", urls, false, false));
        } finally {
            deleteTree(dir);
        }
    }

    private static String pair(String name, String client, boolean viaOverrides, boolean explicit) {
        PersistenceProvider provider = new PersistenceProvider();
        SEPersistenceUnitInfo first = info(name, viaOverrides ? null : A.class.getName());
        SEPersistenceUnitInfo second = info(name, viaOverrides ? null : client);
        Map<String, Object> properties = new HashMap<>();
        if (explicit) {
            properties.put(PersistenceUnitProperties.SESSION_NAME, name);
        }
        if (viaOverrides) {
            properties.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, A.class.getName());
        }
        try (EntityManagerFactory opened = provider.createContainerEntityManagerFactory(first, properties)) {
            assertEquals(A.class.getName(), clientName(opened));
            if (viaOverrides) {
                properties.put(PersistenceUnitProperties.SESSION_CLIENT_CLASS, client);
            }
            try (EntityManagerFactory next = provider.createContainerEntityManagerFactory(second, properties)) {
                String shared = server(opened) == server(next) ? "shared/" : "separate/";
                return shared + clientName(next);
            }
        }
    }

    private static int pairCode(String name, String client, boolean viaOverrides, boolean explicit) {
        try {
            pair(name, client, viaOverrides, explicit);
            fail("expected a validation failure");
            return 0;
        } catch (RuntimeException exception) {
            return code(exception);
        }
    }

    private static String handoff(String name, String client) {
        PersistenceProvider provider = new PersistenceProvider();
        SEPersistenceUnitInfo info = info(name, null);
        provider.getClassTransformer(info, Map.of(PersistenceUnitProperties.SESSION_NAME, name,
                PersistenceUnitProperties.SESSION_CLIENT_CLASS, A.class.getName()));
        try (EntityManagerFactory opened = provider.createContainerEntityManagerFactory(info,
                Map.of(PersistenceUnitProperties.SESSION_NAME, name,
                        PersistenceUnitProperties.SESSION_CLIENT_CLASS, client))) {
            return clientName(opened);
        }
    }

    private static int handoffCode(String name, String client) {
        try {
            handoff(name, client);
            fail("expected a validation failure");
            return 0;
        } catch (RuntimeException exception) {
            return code(exception);
        }
    }

    private static String refresh(boolean deploy) {
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.SESSION_SERVER_CLASS, Special.class.getName());
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info("refresh-" + deploy, null));
        try (EntityManagerFactory opened = Persistence.createEntityManagerFactory("refresh-" + deploy, properties)) {
            if (deploy) {
                assertEquals(Special.class, server(opened).getClass());
            }
            ((JpaEntityManagerFactory) opened).refreshMetadata(null);
            return server(opened).getClass().getName();
        }
    }

    private static EntityManagerFactory openComposite(String name, String client, boolean inherited, boolean explicit, Path jar)
            throws Exception {
        SEPersistenceUnitInfo info = info(name, null);
        info.setJarFileUrls(List.of(jar.toUri().toURL()));
        info.getProperties().remove(PersistenceUnitProperties.JDBC_DRIVER);
        info.getProperties().remove(PersistenceUnitProperties.JDBC_URL);
        info.getProperties().setProperty(PersistenceUnitProperties.COMPOSITE_UNIT, "true");
        Properties defaults = new Properties();
        if (client != null) {
            defaults.setProperty(PersistenceUnitProperties.SESSION_CLIENT_CLASS, client);
        }
        Properties member = inherited ? new Properties(defaults) : defaults;
        member.setProperty(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver");
        member.setProperty(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:" + name);
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info);
        properties.put(PersistenceUnitProperties.WEAVING, "false");
        properties.put(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        properties.put(PersistenceUnitProperties.COMPOSITE_UNIT, "true");
        if (explicit) {
            properties.put(PersistenceUnitProperties.SESSION_NAME, name);
        }
        properties.put(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES, Map.of("member", member));
        return Persistence.createEntityManagerFactory(name, properties);
    }

    private static String compositePair(String name, boolean inherited, boolean explicit, String client, Path jar) throws Exception {
        try (EntityManagerFactory first = openComposite(name, A.class.getName(), inherited, explicit, jar)) {
            assertEquals(A.class.getName(), memberClient(first));
            try (EntityManagerFactory second = openComposite(name, client, inherited, explicit, jar)) {
                return memberClient(second);
            }
        }
    }

    private static int compositeCode(String name, boolean inherited, boolean explicit, String client, Path jar) throws Exception {
        try {
            compositePair(name, inherited, explicit, client, jar);
            fail("expected a validation failure");
            return 0;
        } catch (RuntimeException exception) {
            return code(exception);
        }
    }

    private static String secondAfterRefresh(String name, Path jar, boolean refresh) throws Exception {
        try (EntityManagerFactory first = openComposite(name, null, false, false, jar)) {
            assertEquals(A.class.getName(), memberClient(first));
            if (refresh) {
                ((JpaEntityManagerFactory) first).refreshMetadata(null);
                assertEquals(A.class.getName(), memberClient(first));
            }
            try (EntityManagerFactory second = openComposite(name, null, false, false, jar)) {
                return memberClient(second);
            }
        }
    }

    private static String loaderPair(String name, URL[] urls, boolean explicit, boolean secondHasClient) throws Exception {
        try {
            return loaderResult(name, urls, explicit, secondHasClient);
        } catch (RuntimeException exception) {
            throw exception;
        }
    }

    private static int loaderCode(String name, URL[] urls, boolean explicit, boolean secondHasClient) throws Exception {
        try {
            loaderResult(name, urls, explicit, secondHasClient);
            fail("expected a validation failure");
            return 0;
        } catch (RuntimeException exception) {
            return code(exception);
        }
    }

    private static String loaderResult(String name, URL[] urls, boolean explicit, boolean secondHasClient) throws Exception {
        PersistenceProvider provider = new PersistenceProvider();
        ClassLoader parent = TestSessionComponentBootstrap.class.getClassLoader();
        try (URLClassLoader firstLoader = new URLClassLoader(urls, parent);
                URLClassLoader secondLoader = new URLClassLoader(secondHasClient ? urls : new URL[0], parent)) {
            SEPersistenceUnitInfo first = info(name, "AppClient");
            SEPersistenceUnitInfo second = info(name, "AppClient");
            first.setClassLoader(firstLoader);
            first.setNewTempClassLoader(firstLoader);
            second.setClassLoader(secondLoader);
            second.setNewTempClassLoader(secondLoader);
            Map<String, Object> properties = explicit
                    ? Map.of(PersistenceUnitProperties.SESSION_NAME, name) : Map.of();
            try (EntityManagerFactory opened = provider.createContainerEntityManagerFactory(first, properties)) {
                ClientSession firstClient = server(opened).acquireClientSession();
                try {
                    assertEquals(firstLoader, firstClient.getClass().getClassLoader());
                } finally {
                    firstClient.release();
                }
                try (EntityManagerFactory next = provider.createContainerEntityManagerFactory(second, properties)) {
                    ClientSession secondClient = server(next).acquireClientSession();
                    try {
                        return secondClient.getClass().getClassLoader() == secondLoader ? "B" : "A";
                    } finally {
                        secondClient.release();
                    }
                }
            }
        }
    }

    private static SEPersistenceUnitInfo info(String name, String client) {
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName(name);
        info.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        info.setPersistenceXMLSchemaVersion("4.0");
        info.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        info.setClassLoader(TestSessionComponentBootstrap.class.getClassLoader());
        info.setNewTempClassLoader(TestSessionComponentBootstrap.class.getClassLoader());
        info.setPersistenceUnitRootUrl(TestSessionComponentBootstrap.class.getProtectionDomain().getCodeSource().getLocation());
        info.setExcludeUnlistedClasses(true);
        Properties properties = new Properties();
        properties.setProperty(PersistenceUnitProperties.WEAVING, "false");
        properties.setProperty(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        properties.setProperty(PersistenceUnitProperties.JDBC_URL, "jdbc:h2:mem:" + name);
        properties.setProperty(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver");
        if (client != null) {
            properties.setProperty(PersistenceUnitProperties.SESSION_CLIENT_CLASS, client);
        }
        info.setProperties(properties);
        return info;
    }

    private static ServerSession server(EntityManagerFactory factory) {
        return factory.unwrap(JpaEntityManagerFactory.class).getServerSession();
    }

    private static String clientName(EntityManagerFactory factory) {
        ClientSession client = server(factory).acquireClientSession();
        try {
            return client.getClass().getName();
        } finally {
            client.release();
        }
    }

    private static String memberClient(EntityManagerFactory factory) {
        SessionBroker broker = (SessionBroker) factory.unwrap(AbstractSession.class);
        ServerSession session = (ServerSession) broker.getSessionsByName().values().iterator().next();
        ClientSession client = session.acquireClientSession();
        try {
            return client.getClass().getName();
        } finally {
            client.release();
        }
    }

    private static Path memberJar(boolean declared) throws Exception {
        Path jar = Files.createTempFile("registry-members-", ".jar");
        String property = declared
                ? "<property name=\"eclipselink.session.client\" value=\"" + A.class.getName() + "\"/>"
                : "";
        String xml = """
                <persistence xmlns="https://jakarta.ee/xml/ns/persistence"
                    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                    xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence https://jakarta.ee/xml/ns/persistence/persistence_4_0.xsd"
                    version="4.0">
                  <persistence-unit name="member" transaction-type="RESOURCE_LOCAL">
                    <provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>
                    <exclude-unlisted-classes>true</exclude-unlisted-classes>
                    <validation-mode>NONE</validation-mode>
                    <properties>
                      <property name="eclipselink.composite-unit.member" value="true"/>
                      %s
                    </properties>
                  </persistence-unit>
                </persistence>
                """.formatted(property);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("META-INF/persistence.xml"));
            out.write(xml.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jar;
    }

    private static void compileAppClient(Path directory) throws Exception {
        Path source = directory.resolve("AppClient.java");
        Files.writeString(source, """
                import org.eclipse.persistence.sessions.server.ClientSession;
                import org.eclipse.persistence.sessions.server.ConnectionPolicy;
                import org.eclipse.persistence.sessions.server.ServerSession;
                import java.util.Map;
                public class AppClient extends ClientSession {
                    public AppClient(ServerSession server, ConnectionPolicy policy, Map properties) {
                        super(server, policy, properties);
                    }
                }
                """);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        List<String> options = new ArrayList<>();
        options.add("-d");
        options.add(directory.toString());
        options.add(source.toString());
        try (OutputStream none = OutputStream.nullOutputStream()) {
            if (compiler.run(null, none, none, options.toArray(String[]::new)) != 0) {
                fail("AppClient did not compile");
            }
        }
    }

    private static void deleteTree(Path directory) throws Exception {
        try (var paths = Files.walk(directory)) {
            paths.sorted((left, right) -> right.compareTo(left)).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (Exception ignored) {
                    // The temporary class directory is only for this test.
                }
            });
        }
    }

    private static int code(RuntimeException exception) {
        for (Throwable current = exception; current != null; current = current.getCause()) {
            if (current instanceof ValidationException validation) {
                return validation.getErrorCode();
            }
        }
        throw exception;
    }
}
