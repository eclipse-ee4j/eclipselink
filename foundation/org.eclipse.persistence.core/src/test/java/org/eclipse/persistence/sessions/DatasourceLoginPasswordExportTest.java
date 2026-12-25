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

// Contributors:
//     Contributors to the Eclipse Foundation - omit a clear password from deployment output
package org.eclipse.persistence.sessions;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Hashtable;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.naming.Context;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.eis.EISLogin;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.remote.RemoteSessionController;
import org.eclipse.persistence.internal.sessions.remote.Transporter;
import org.eclipse.persistence.internal.sessions.factories.SessionsFactory;
import org.eclipse.persistence.internal.sessions.factories.XMLSessionConfigProject_11_1_1;
import org.eclipse.persistence.internal.sessions.factories.XMLSessionConfigWriter;
import org.eclipse.persistence.internal.sessions.factories.model.SessionConfigs;
import org.eclipse.persistence.internal.sessions.factories.model.login.DatabaseLoginConfig;
import org.eclipse.persistence.internal.sessions.factories.model.rcm.RemoteCommandManagerConfig;
import org.eclipse.persistence.internal.sessions.factories.model.session.DatabaseSessionConfig;
import org.eclipse.persistence.internal.sessions.factories.model.transport.RMITransportManagerConfig;
import org.eclipse.persistence.internal.sessions.factories.model.transport.naming.JNDINamingServiceConfig;
import org.eclipse.persistence.oxm.XMLContext;
import org.eclipse.persistence.sessions.coordination.CommandProcessor;
import org.eclipse.persistence.sessions.coordination.RemoteCommandManager;
import org.eclipse.persistence.sessions.coordination.TransportManager;
import org.eclipse.persistence.sessions.coordination.rmi.RMITransportManager;
import org.eclipse.persistence.internal.codegen.NonreflectiveMethodDefinition;
import org.eclipse.persistence.sessions.factories.ProjectClassGenerator;
import org.eclipse.persistence.sessions.factories.TableCreatorClassGenerator;
import org.eclipse.persistence.sessions.factories.XMLProjectReader;
import org.eclipse.persistence.sessions.factories.XMLProjectWriter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class DatasourceLoginPasswordExportTest {
    private String previousKey;

    @BeforeEach
    public void clearKey() {
        previousKey = System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
    }

    @AfterEach
    public void restoreKey() {
        if (previousKey == null) {
            System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        } else {
            System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, previousKey);
        }
    }

    @Test
    public void rejectedKeyDoesNotRevealTheLoginInAnXmlError() {
        checkXmlError(false);
    }

    @Test
    public void rejectedKeyDoesNotRevealTheNamingPasswordInAnXmlError() {
        checkXmlError(true);
    }

    private void checkXmlError(boolean jndi) {
        String clear = marker();
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, hexKey());
        DatabaseLoginConfig login = new DatabaseLoginConfig();
        JNDINamingServiceConfig naming = jndi ? naming(clear) : null;
        if (!jndi) {
            login.setPassword(clear);
        }
        String stored = jndi ? naming.getExportablePassword() : login.getExportablePassword();
        String xml = sessionXml(login, naming).replace(stored, clear);
        assertTrue(xml.contains(clear));
        withRejectedKey(() -> {
            var reader = new XMLContext(new XMLSessionConfigProject_11_1_1()).createUnmarshaller();
            RuntimeException failure = assertThrows(RuntimeException.class, () -> reader.unmarshal(new StringReader(xml)));
            StringWriter trace = new StringWriter();
            failure.printStackTrace(new java.io.PrintWriter(trace));
            assertFalse(trace.toString().contains(clear));
        });
    }

    @Test
    public void clearPasswordIsOmittedFromProjectOutput() {
        String marker = marker();
        Project project = project(marker);
        assertFalse(javaText(project).contains(marker));
        assertFalse(xmlText(project).contains(marker));
    }

    @Test
    public void keySetAfterPasswordDoesNotMakeTheStoredValueExportable() throws Exception {
        String marker = marker();
        String database = "late" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + database;
        try (Connection keeper = DriverManager.getConnection(url, "sa", marker)) {
            DatabaseLogin login = new DatabaseLogin();
            login.setConnector(new DefaultConnector("org.h2.Driver", "jdbc:h2:mem:", database));
            login.setUserName("sa");
            login.setPassword(marker);
            Project project = new Project(login);
            System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, hexKey());
            assertNull(login.getExportablePassword());
            String java = javaText(project);
            String xml = xmlText(project);
            assertFalse(java.contains("setEncryptedPassword"));
            assertFalse(xml.contains("password"));
            Project restored = XMLProjectReader.read(new StringReader(xml), getClass().getClassLoader());
            DatabaseLogin imported = (DatabaseLogin) restored.getDatasourceLogin();
            assertThrows(RuntimeException.class, () -> imported.connectToDatasource(null, null));
            assertTrue(keeper.isValid(2));
        }
    }

    @Test
    public void clearEisPasswordIsNotExportable() {
        String marker = marker();
        EISLogin login = new EISLogin();
        login.setPassword(marker);
        assertNull(login.getExportablePassword());
        assertEquals(marker, login.getPassword());
        Project project = new Project(login);
        assertFalse(javaText(project).contains(marker));
        assertFalse(xmlText(project).contains(marker));
    }

    @Test
    public void tableCreatorExportsCiphertextThatStillAuthenticates() throws Exception {
        String marker = marker();
        String database = "creator" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + database;
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, hexKey());
        try (Connection keeper = DriverManager.getConnection(url, "sa", marker)) {
            DatabaseLogin login = new DatabaseLogin();
            login.setConnector(new DefaultConnector("org.h2.Driver", "jdbc:h2:mem:", database));
            login.setUserName("sa");
            login.useNativeSequencing();
            login.setPassword(marker);
            String ciphertext = login.getExportablePassword();
            assertNotNull(ciphertext);
            String source = new TableCreatorClassGenerator() {
                String render(DatabaseLogin value) {
                    NonreflectiveMethodDefinition method = buildLoginMethod(value);
                    return method.toString();
                }
            }.render(login);
            assertTrue(source.contains("setEncryptedPassword(\"" + ciphertext + "\")"));
            assertFalse(source.contains("setPassword("));
            DatabaseLogin restored = new DatabaseLogin();
            restored.setConnector(new DefaultConnector("org.h2.Driver", "jdbc:h2:mem:", database));
            restored.setUserName("sa");
            restored.setEncryptedPassword(ciphertext);
            try (Connection connection = (Connection) restored.connectToDatasource(null, null)) {
                assertTrue(connection.isValid(2));
            }
            assertTrue(keeper.isValid(2));
        }
    }

    @Test
    public void exportedCiphertextStillAuthenticates() throws Exception {
        String marker = marker();
        String database = "export" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + database;
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, hexKey());
        try (Connection keeper = DriverManager.getConnection(url, "sa", marker)) {
            DatabaseLogin login = new DatabaseLogin();
            login.setConnector(new DefaultConnector("org.h2.Driver", "jdbc:h2:mem:", database));
            login.setUserName("sa");
            login.setPassword(marker);
            String ciphertext = login.getExportablePassword();
            assertNotNull(ciphertext);
            assertFalse(ciphertext.contains(marker));
            Project project = new Project(login);
            String java = javaText(project);
            String xml = xmlText(project);
            assertTrue(java.contains("setEncryptedPassword(\"" + ciphertext + "\")"));
            assertTrue(xml.contains(ciphertext));
            assertFalse(java.contains(marker));
            assertFalse(xml.contains(marker));

            Project restored = XMLProjectReader.read(new StringReader(xml), getClass().getClassLoader());
            DatabaseLogin imported = (DatabaseLogin) restored.getDatasourceLogin();
            try (Connection connection = (Connection) imported.connectToDatasource(null, null)) {
                assertTrue(connection.isValid(2));
            }
            assertTrue(keeper.isValid(2));
        }
    }

    @Test
    public void clearSessionPasswordIsOmittedAndStaysClear() throws Exception {
        String marker = marker();
        DatabaseLoginConfig loginConfig = new DatabaseLoginConfig();
        loginConfig.setPassword(marker);
        assertFalse(sessionXml(loginConfig, null).contains(marker));
        DatabaseLogin login = runtimeLogin(loginConfig, null);
        assertEquals(marker, login.getPassword());
        assertNull(login.getExportablePassword());
    }

    @Test
    public void keySetAfterSessionPasswordDoesNotMakeItExportable() throws Exception {
        String marker = marker();
        DatabaseLoginConfig loginConfig = new DatabaseLoginConfig();
        loginConfig.setPassword(marker);
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, hexKey());
        assertNull(loginConfig.getExportablePassword());
        assertFalse(sessionXml(loginConfig, null).contains(marker));
        DatabaseLogin login = runtimeLogin(loginConfig, null);
        assertEquals(marker, login.getPassword());
        assertNull(login.getExportablePassword());
    }

    @Test
    public void failedLoginPasswordUpdateKeepsPreviousValueOutOfSessionsXml() {
        String previous = marker();
        DatabaseLoginConfig login = new DatabaseLoginConfig();
        login.setPassword(previous);
        withRejectedKey(() -> {
            assertThrows(ValidationException.class, () -> login.setPassword(marker()));
            assertFalse(sessionXml(login, null).contains(previous));
            assertTrue(login.isPasswordStoredInClear());
            assertEquals(previous, login.getPassword());
        });
    }

    @Test
    public void failedNamingPasswordUpdateKeepsPreviousValueOutOfSessionsXml() {
        String previous = marker();
        JNDINamingServiceConfig config = naming(previous);
        withRejectedKey(() -> {
            assertThrows(ValidationException.class, () -> config.setPassword(marker()));
            assertFalse(sessionXml(new DatabaseLoginConfig(), config).contains(previous));
            assertTrue(config.isPasswordStoredInClear());
            assertEquals(previous, config.getPassword());
        });
    }

    @Test
    public void failedTransportPasswordUpdateKeepsPreviousCredentialUsable() throws Exception {
        String previous = UUID.randomUUID().toString().replace("-", "");
        TransportManager transport = new RMITransportManager(null);
        transport.setPassword(previous);
        withRejectedKey(() -> assertThrows(ValidationException.class, () -> transport.setPassword(marker())));
        assertEquals(previous, transport.getPassword());
        assertTrue(passwordStoredInClear(transport));
    }

    @Test
    public void failedLoginUpdateStillAllowsALaterEncryptedPassword() {
        String previous = marker();
        DatabaseLoginConfig login = new DatabaseLoginConfig();
        login.setPassword(previous);
        withRejectedKey(() -> assertThrows(ValidationException.class, () -> login.setPassword(marker())));
        String replacement = marker();
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, hexKey());
        login.setPassword(replacement);
        assertFalse(login.isPasswordStoredInClear());
        String xml = sessionXml(login, null);
        assertFalse(xml.contains(previous));
        assertFalse(xml.contains(replacement));
        assertEquals(replacement, login.getPassword());
    }

    @Test
    public void encryptedSessionPasswordIsWrittenAndRestored() throws Exception {
        String marker = marker();
        String database = "session" + UUID.randomUUID().toString().replace("-", "");
        String url = "jdbc:h2:mem:" + database;
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, hexKey());
        try (Connection keeper = DriverManager.getConnection(url, "sa", marker)) {
            DatabaseLoginConfig loginConfig = new DatabaseLoginConfig();
            loginConfig.setDriverClass("org.h2.Driver");
            loginConfig.setConnectionURL(url);
            loginConfig.setUsername("sa");
            loginConfig.setPassword(marker);
            String ciphertext = loginConfig.getExportablePassword();
            assertNotNull(ciphertext);
            assertFalse(ciphertext.contains(marker));
            String xml = sessionXml(loginConfig, null);
            assertTrue(xml.contains(ciphertext));
            assertFalse(xml.contains(marker));
            SessionConfigs read = (SessionConfigs) new XMLContext(new XMLSessionConfigProject_11_1_1())
                    .createUnmarshaller().unmarshal(new StringReader(xml));
            DatabaseLogin login = (DatabaseLogin) new SessionsFactory()
                    .buildSessionConfigs(read, getClass().getClassLoader())
                    .get("export").getDatasourceLogin();
            assertEquals(ciphertext, login.getExportablePassword());
            try (Connection connection = (Connection) login.connectToDatasource(null, null)) {
                assertTrue(connection.isValid(2));
            }
            assertTrue(keeper.isValid(2));
        }
    }

    @Test
    public void clearJndiPasswordIsOmittedAndStaysClear() throws Exception {
        String marker = marker();
        JNDINamingServiceConfig naming = naming(marker);
        assertFalse(sessionXml(new DatabaseLoginConfig(), naming).contains(marker));
        TransportManager transport = runtimeTransport(new DatabaseLoginConfig(), naming);
        assertEquals(marker, transport.getPassword());
        assertTrue(passwordStoredInClear(transport));
    }

    @Test
    public void encryptedJndiPasswordIsWrittenAndRestored() throws Exception {
        String marker = marker();
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, hexKey());
        JNDINamingServiceConfig naming = naming(marker);
        String ciphertext = naming.getExportablePassword();
        assertNotNull(ciphertext);
        String xml = sessionXml(new DatabaseLoginConfig(), naming);
        assertTrue(xml.contains(ciphertext));
        assertFalse(xml.contains(marker));
        TransportManager transport = runtimeTransport(new DatabaseLoginConfig(), naming);
        assertEquals(marker, transport.getPassword());
        assertEquals(ciphertext, transport.getEncryptedPassword());
        assertFalse(passwordStoredInClear(transport));
    }

    @Test
    public void remoteLoginOmitsThePassword() throws Exception {
        String marker = marker();
        DatabaseLogin login = new DatabaseLogin();
        login.setUserName("sa");
        login.setPassword(marker);
        DatabaseSessionImpl session = (DatabaseSessionImpl) new Project(login).createDatabaseSession();
        Transporter transporter = new RemoteSessionController(session).getLogin();
        assertEquals(marker, session.getDatasourceLogin().getPassword());
        DatabaseLogin sent = (DatabaseLogin) transporter.getObject();
        assertNull(sent.getPassword());
        assertEquals(login.getDatasourcePlatform().getClass(), sent.getDatasourcePlatform().getClass());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(transporter);
        }
        assertFalse(new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1).contains(marker));
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            Transporter read = (Transporter) in.readObject();
            DatabaseLogin remote = (DatabaseLogin) read.getObject();
            assertNull(remote.getPassword());
            assertEquals(login.getDatasourcePlatform().getClass(), remote.getDatasourcePlatform().getClass());
        }
    }

    @Test
    public void remoteLoginKeepsCiphertext() throws Exception {
        String token = "cipher-token";
        DatabaseLogin login = new DatabaseLogin();
        login.setUserName("sa");
        login.setEncryptedPassword(token);
        DatabaseSessionImpl session = (DatabaseSessionImpl) new Project(login).createDatabaseSession();
        Transporter transporter = new RemoteSessionController(session).getLogin();
        assertEquals(token, session.getDatasourceLogin().getPassword());
        DatabaseLogin sent = (DatabaseLogin) transporter.getObject();
        assertEquals(token, sent.getPassword());
        assertEquals(login.getDatasourcePlatform().getClass(), sent.getDatasourcePlatform().getClass());
    }

    @Test
    public void transportTraceOmitsTheCredential() {
        assertTransportTrace(false, false);
    }

    @Test
    public void transportTraceOmitsTheCredentialWhenTheKeyIsSetAfter() {
        assertTransportTrace(true, false);
    }

    @Test
    public void transportTraceOmitsTheCredentialWhenTheKeyIsSetBefore() {
        assertTransportTrace(false, true);
    }

    private static void assertTransportTrace(boolean setKeyAfterPassword, boolean setKeyBeforePassword) {
        String marker = marker();
        if (setKeyBeforePassword) {
            System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, hexKey());
        }
        AtomicBoolean lookup = new AtomicBoolean();
        AtomicBoolean logged = new AtomicBoolean();
        AtomicBoolean sawClear = new AtomicBoolean();
        CommandProcessor processor = (CommandProcessor) Proxy.newProxyInstance(
                DatasourceLoginPasswordExportTest.class.getClassLoader(),
                new Class<?>[] {CommandProcessor.class},
                (proxy, method, args) -> {
                    if ("shouldLogMessages".equals(method.getName())) {
                        return true;
                    }
                    if ("logMessage".equals(method.getName())) {
                        logged.set(true);
                        if (args != null && args.length > 1 && String.valueOf(args[1]).contains(marker)) {
                            sawClear.set(true);
                        }
                        return null;
                    }
                    if (boolean.class.equals(method.getReturnType())) {
                        return false;
                    }
                    if (int.class.equals(method.getReturnType())) {
                        return 0;
                    }
                    return null;
                });
        RMITransportManager transport = new RMITransportManager(new RemoteCommandManager(processor)) {
            @Override
            public Context getContext(Hashtable properties) {
                lookup.set(true);
                assertEquals(marker, properties.get(Context.SECURITY_CREDENTIALS));
                return null;
            }
        };
        transport.setPassword(marker);
        if (setKeyAfterPassword) {
            System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, hexKey());
        }
        logged.set(false);
        transport.getRemoteHostContext(null);
        assertTrue(lookup.get());
        assertTrue(logged.get());
        assertFalse(sawClear.get());
    }

    private static Project project(String marker) {
        DatabaseLogin login = new DatabaseLogin();
        login.setUserName("test");
        login.setPassword(marker);
        return new Project(login);
    }

    private static String javaText(Project project) {
        StringWriter writer = new StringWriter();
        ProjectClassGenerator.write(project, "review.ExampleProject", writer);
        assertTrue(writer.getBuffer().length() > 0);
        return writer.toString();
    }

    private static String xmlText(Project project) {
        StringWriter writer = new StringWriter();
        XMLProjectWriter.write(project, writer);
        assertTrue(writer.getBuffer().length() > 0);
        return writer.toString();
    }

    private static JNDINamingServiceConfig naming(String marker) {
        JNDINamingServiceConfig naming = new JNDINamingServiceConfig();
        naming.setUsername("sa");
        naming.setInitialContextFactoryName("org.example.Factory");
        naming.setPropertyConfigs(List.of());
        naming.setPassword(marker);
        return naming;
    }

    private static String sessionXml(DatabaseLoginConfig loginConfig, JNDINamingServiceConfig naming) {
        StringWriter writer = new StringWriter();
        XMLSessionConfigWriter.write(sessionConfigs(loginConfig, naming), writer);
        assertTrue(writer.getBuffer().length() > 0);
        return writer.toString();
    }

    private static DatabaseLogin runtimeLogin(DatabaseLoginConfig loginConfig, JNDINamingServiceConfig naming) {
        return (DatabaseLogin) runtimeSession(loginConfig, naming).getDatasourceLogin();
    }

    private static TransportManager runtimeTransport(DatabaseLoginConfig loginConfig, JNDINamingServiceConfig naming) {
        return ((RemoteCommandManager) runtimeSession(loginConfig, naming).getCommandManager()).getTransportManager();
    }

    private static DatabaseSessionImpl runtimeSession(DatabaseLoginConfig loginConfig, JNDINamingServiceConfig naming) {
        return (DatabaseSessionImpl) new SessionsFactory()
                .buildSessionConfigs(sessionConfigs(loginConfig, naming), DatasourceLoginPasswordExportTest.class.getClassLoader())
                .get("export");
    }

    private static SessionConfigs sessionConfigs(DatabaseLoginConfig loginConfig, JNDINamingServiceConfig naming) {
        DatabaseSessionConfig session = new DatabaseSessionConfig();
        session.setName("export");
        session.setLoginConfig(loginConfig);
        if (naming != null) {
            RMITransportManagerConfig transport = new RMITransportManagerConfig();
            transport.setSendMode("Synchronous");
            transport.setOnConnectionError("KeepConnection");
            transport.setJNDINamingServiceConfig(naming);
            RemoteCommandManagerConfig remote = new RemoteCommandManagerConfig();
            remote.setChannel("channel");
            remote.setTransportManagerConfig(transport);
            session.setRemoteCommandManagerConfig(remote);
        }
        SessionConfigs configs = new SessionConfigs();
        configs.addSessionConfig(session);
        return configs;
    }

    private static boolean passwordStoredInClear(TransportManager transport) throws Exception {
        Field field = TransportManager.class.getDeclaredField("passwordStoredInClear");
        field.setAccessible(true);
        return field.getBoolean(transport);
    }

    private static void withRejectedKey(Runnable check) {
        String previous = System.getProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, "invalid");
        try {
            check.run();
        } finally {
            if (previous == null) {
                System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
            } else {
                System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, previous);
            }
        }
    }

    private static String marker() {
        return "Synthetic" + UUID.randomUUID().toString().replace("-", "");
    }

    private static String hexKey() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
