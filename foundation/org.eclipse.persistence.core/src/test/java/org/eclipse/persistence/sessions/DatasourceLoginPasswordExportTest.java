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

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Hashtable;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.naming.Context;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.eis.EISLogin;
import org.eclipse.persistence.sessions.coordination.CommandProcessor;
import org.eclipse.persistence.sessions.coordination.RemoteCommandManager;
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

    private static String marker() {
        return "Synthetic" + UUID.randomUUID().toString().replace("-", "");
    }

    private static String hexKey() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
