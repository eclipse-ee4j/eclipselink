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
//     Contributors to the Eclipse Foundation - require an external AES key
package org.eclipse.persistence.testing.tests.junit.security;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.security.JCEEncryptor;
import org.eclipse.persistence.internal.sessions.factories.model.login.DatabaseLoginConfig;
import org.eclipse.persistence.internal.sessions.factories.model.transport.naming.JNDINamingServiceConfig;
import org.eclipse.persistence.internal.security.Securable;
import org.eclipse.persistence.sessions.Connector;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.coordination.rmi.RMITransportManager;
import org.eclipse.persistence.tools.security.JCEEncryptorCmd;
import org.junit.Assert;
import org.junit.Test;

/**
 * Database-free checks that password encryption uses a caller-supplied AES key.
 */
public class JCEEncryptorExternalKeyTest {

    @Test
    public void roundTripUsesTheExternalKey() throws Exception {
        String plain = "round-trip-password";
        String previous = replaceEncryptorKey(randomAesKey());
        try {
            Securable encryptor = new JCEEncryptor();
            String encrypted = encryptor.encryptPassword(plain);
            Assert.assertNotEquals(plain, encrypted);
            Assert.assertEquals(plain, encryptor.decryptPassword(encrypted));
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void encryptThrowsWhenKeyPropertyIsUnset() throws Exception {
        String previous = replaceEncryptorKey(null);
        try {
            Securable encryptor = new JCEEncryptor();
            try {
                encryptor.encryptPassword("needs-a-key");
                Assert.fail("encrypt must throw when the key property is unset");
            } catch (ValidationException expected) {
                Assert.assertNotNull(expected);
            }
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void decryptThrowsWhenKeyPropertyIsUnset() throws Exception {
        String plain = "decrypt-needs-a-key";
        String previous = replaceEncryptorKey(randomAesKey());
        String encrypted;
        try {
            encrypted = new JCEEncryptor().encryptPassword(plain);
            replaceEncryptorKey(null);
            try {
                new JCEEncryptor().decryptPassword(encrypted);
                Assert.fail("decrypt must throw when the key property is unset");
            } catch (ValidationException expected) {
                Assert.assertNotNull(expected);
            }
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void ciphertextDoesNotDecryptUnderADifferentKey() throws Exception {
        String plain = "not-the-other-key";
        String keyA = randomAesKey();
        String keyB = differentAesKey(keyA);
        String previous = replaceEncryptorKey(keyA);
        try {
            String encrypted = new JCEEncryptor().encryptPassword(plain);
            System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, keyB);
            Securable encryptor = new JCEEncryptor();
            try {
                String decrypted = encryptor.decryptPassword(encrypted);
                Assert.assertNotEquals("ciphertext must not open under a different key", plain, decrypted);
            } catch (ValidationException differentKey) {
                Assert.assertNotNull(differentKey);
            }
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void missingEncryptionClassStillThrows() {
        String previous = replaceEncryptorKey(null);
        try {
            DatabaseLogin login = new DatabaseLogin();
            login.setEncryptionClassName("class.does.not.exist");
            try {
                login.setPassword("password");
                Assert.fail("a missing encryption class must throw");
            } catch (ValidationException expected) {
                Assert.assertNotNull(expected.getMessage());
            }
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void configModelKeepsAClearPasswordWhenNoKeyIsSet() {
        String previous = replaceEncryptorKey(null);
        try {
            DatabaseLoginConfig config = new DatabaseLoginConfig();
            config.setPassword("secret");
            Assert.assertEquals("secret", config.getEncryptedPassword());
            Assert.assertEquals("secret", config.getPassword());
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void configModelEncryptsWhenAKeyIsSet() {
        String previous = replaceEncryptorKey(randomAesKey());
        try {
            DatabaseLoginConfig config = new DatabaseLoginConfig();
            config.setPassword("secret");
            Assert.assertNotEquals(config.getEncryptedPassword(), "secret");
            Assert.assertEquals("secret", config.getPassword());
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void loginKeepsAClearPasswordWhenNoKeyIsSet() {
        String previous = replaceEncryptorKey(null);
        try {
            DatabaseLogin login = new DatabaseLogin();
            login.setPassword("test");
            Assert.assertEquals("test", login.getPassword());
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void hex32PasswordStaysClearWhenNoKeyIsSet() throws Exception {
        String credential = randomHex(16);
        Object stored = passwordSeenByConnector(credential, null);
        Assert.assertEquals(credential, stored);
    }

    @Test
    public void hex64PasswordStaysClearWhenNoKeyIsSet() throws Exception {
        String credential = randomHex(32);
        Object stored = passwordSeenByConnector(credential, null);
        Assert.assertEquals(credential, stored);
    }

    @Test
    public void nonHexPasswordStaysClearWhenNoKeyIsSet() throws Exception {
        String credential = "test-" + randomHex(8);
        Object stored = passwordSeenByConnector(credential, null);
        Assert.assertEquals(credential, stored);
    }

    @Test
    public void hex32PasswordIsEncryptedWhenKeyIsSet() throws Exception {
        String credential = randomHex(16);
        Object stored = passwordSeenByConnector(credential, randomAesKey());
        Assert.assertTrue(stored instanceof char[]);
        Assert.assertNotEquals(credential, new String((char[]) stored));
    }

    @Test
    public void nonEmptyCharPasswordWithoutEncryptorIsLeftInPlace() throws Exception {
        DatabaseLogin login = new DatabaseLogin();
        CapturingConnector connector = new CapturingConnector();
        login.setConnector(connector);
        Properties properties = new Properties();
        properties.put("password", new char[] {'a', 'b', 'c'});
        login.setProperties(properties);
        login.connectToDatasource(null, null);
        Assert.assertTrue(connector.password instanceof char[]);
        Assert.assertEquals("abc", new String((char[]) connector.password));
    }

    @Test
    public void emptyCharPasswordWithoutEncryptorBecomesEmptyString() throws Exception {
        DatabaseLogin login = new DatabaseLogin();
        CapturingConnector connector = new CapturingConnector();
        login.setConnector(connector);
        Properties properties = new Properties();
        properties.put("password", new char[0]);
        login.setProperties(properties);
        login.connectToDatasource(null, null);
        Assert.assertEquals("", connector.password);
    }

    @Test
    public void customDatabaseLoginEncryptsWhenKeyIsUnset() {
        String previous = replaceEncryptorKey(null);
        try {
            CountingProvider.calls = 0;
            DatabaseLogin login = new DatabaseLogin();
            login.setEncryptionClassName(CountingProvider.class.getName());
            login.setPassword("test-" + randomHex(8));
            Assert.assertEquals(1, CountingProvider.calls);
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void loginConfigKeepsHexPasswordWhenKeyIsUnset() {
        String previous = replaceEncryptorKey(null);
        try {
            String credential = randomHex(16);
            DatabaseLoginConfig config = new DatabaseLoginConfig();
            config.setPassword(credential);
            Assert.assertEquals(credential, config.getEncryptedPassword());
            Assert.assertEquals(credential, config.getPassword());
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void customLoginConfigEncryptsWhenKeyIsUnset() {
        assertCustomConfigEncrypts(new DatabaseLoginConfig());
    }

    @Test
    public void namingConfigKeepsHexPasswordWhenKeyIsUnset() {
        String previous = replaceEncryptorKey(null);
        try {
            String credential = randomHex(16);
            JNDINamingServiceConfig config = new JNDINamingServiceConfig();
            config.setPassword(credential);
            Assert.assertEquals(credential, config.getEncryptedPassword());
            Assert.assertEquals(credential, config.getPassword());
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void customNamingConfigEncryptsWhenKeyIsUnset() {
        assertCustomConfigEncrypts(new JNDINamingServiceConfig());
    }

    @Test
    public void transportKeepsHexPasswordWhenKeyIsUnset() {
        String previous = replaceEncryptorKey(null);
        try {
            String credential = randomHex(16);
            RMITransportManager transport = new RMITransportManager(null);
            transport.setPassword(credential);
            Assert.assertEquals(credential, transport.getPassword());
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void transportEncryptsHexPasswordWhenKeyIsSet() {
        String previous = replaceEncryptorKey(randomAesKey());
        try {
            String credential = randomHex(16);
            RMITransportManager transport = new RMITransportManager(null);
            transport.setPassword(credential);
            Assert.assertNotEquals(credential, transport.getEncryptedPassword());
            Assert.assertEquals(credential, transport.getPassword());
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void customTransportEncryptsWhenKeyIsUnset() {
        String previous = replaceEncryptorKey(null);
        try {
            CountingProvider.calls = 0;
            String credential = "test-" + randomHex(8);
            RMITransportManager transport = new RMITransportManager(null);
            transport.setEncryptionClassName(CountingProvider.class.getName());
            transport.setPassword(credential);
            Assert.assertEquals(1, CountingProvider.calls);
            Assert.assertEquals(credential, transport.getPassword());
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void commandUsageDocumentsMigrationAndEnvNames() {
        String output = captureCommand(new String[] {"-help"});
        Assert.assertTrue(output.contains("ECLIPSELINK_PASSWORD"));
        Assert.assertTrue(output.contains(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY_ENV));
        Assert.assertTrue(output.contains("original clear password"));
        Assert.assertTrue(output.contains("cannot decrypt"));
        Assert.assertTrue(output.contains("built-in key"));
    }

    @Test
    public void commandDoesNotPrintAPasswordThatContainsASpace() throws Exception {
        String previous = replaceEncryptorKey(randomAesKey());
        try {
            String output = captureCommand(new String[] {"-ip", "hello world"});
            Assert.assertFalse(output.contains("hello world"));
            Assert.assertTrue(output.contains("reencrypted"));
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void commandEncryptsClearHexArguments() throws Exception {
        String previous = replaceEncryptorKey(randomAesKey());
        try {
            for (int bytes : new int[] {16, 32}) {
                String plain = randomHex(bytes);
                assertCommandRoundTrip(plain, captureCommand(new String[] {"-ip", plain}));
            }
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void commandEncryptsClearHexFromEnvironment() throws Exception {
        String key = randomAesKey();
        String previous = replaceEncryptorKey(key);
        try {
            for (int bytes : new int[] {16, 32}) {
                String plain = randomHex(bytes);
                ProbeResult result = runProbe(null, "probe-env", Map.of(
                        JCEEncryptorCmd.PASSWORD_ENVIRONMENT, plain,
                        SystemProperties.SECURITY_ENCRYPTOR_AES_KEY_ENV, key));
                Assert.assertEquals(0, result.exitCode);
                Assert.assertFalse(result.output.contains(key));
                assertCommandRoundTrip(plain, result.output);
            }
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    private static void assertCommandRoundTrip(String plain, String output) throws Exception {
        Assert.assertFalse(output.contains(plain));
        String cipher = output.substring(output.lastIndexOf(':') + 1).trim();
        Assert.assertTrue("The command must preserve the original password",
                plain.equals(new JCEEncryptor().decryptPassword(cipher)));
    }

    @Test
    public void environmentSuppliesPasswordAndKey() throws Exception {
        String plain = "hello world";
        String key = randomAesKey();
        Map<String, String> env = new HashMap<>();
        env.put(JCEEncryptorCmd.PASSWORD_ENVIRONMENT, plain);
        env.put(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY_ENV, key);
        ProbeResult result = runProbe(null, "probe-env", env);
        Assert.assertEquals(result.output, 0, result.exitCode);
        Assert.assertFalse(result.output.contains(plain));
        Assert.assertFalse(result.output.contains(key));
        Assert.assertTrue(result.output.contains("reencrypted"));
        String cipher = result.output.substring(result.output.lastIndexOf(':') + 1).trim();
        String previous = replaceEncryptorKey(key);
        try {
            Assert.assertEquals(plain, new JCEEncryptor().decryptPassword(cipher));
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    @Test
    public void systemPropertyKeyWinsOverEnvironmentKey() throws Exception {
        String plain = "property-wins";
        String propertyKey = randomAesKey();
        String envKey = differentAesKey(propertyKey);
        Map<String, String> env = new HashMap<>();
        env.put(JCEEncryptorCmd.PASSWORD_ENVIRONMENT, plain);
        env.put(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY_ENV, envKey);
        ProbeResult result = runProbe(propertyKey, "probe-env", env);
        Assert.assertEquals(result.output, 0, result.exitCode);
        Assert.assertFalse(result.output.contains(plain));
        Assert.assertFalse(result.output.contains(propertyKey));
        Assert.assertFalse(result.output.contains(envKey));
        String cipher = result.output.substring(result.output.lastIndexOf(':') + 1).trim();
        String previous = replaceEncryptorKey(propertyKey);
        try {
            Assert.assertEquals(plain, new JCEEncryptor().decryptPassword(cipher));
            replaceEncryptorKey(envKey);
            try {
                String opened = new JCEEncryptor().decryptPassword(cipher);
                Assert.assertNotEquals(plain, opened);
            } catch (ValidationException differentKey) {
                Assert.assertNotNull(differentKey);
            }
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    /**
     * Child process entry. JUnit does not call this.
     * Prints only ciphertext or a status word. Does not print the password or the key.
     */
    public static void main(String[] args) throws Exception {
        if (args.length == 1 && "probe-env".equals(args[0])) {
            JCEEncryptorCmd.main(new String[0]);
        }
    }

    private static void assertCustomConfigEncrypts(Object config) {
        String previous = replaceEncryptorKey(null);
        try {
            CountingProvider.calls = 0;
            String credential = "test-" + randomHex(8);
            if (config instanceof DatabaseLoginConfig login) {
                login.setEncryptionClass(CountingProvider.class.getName());
                login.setPassword(credential);
            } else {
                JNDINamingServiceConfig naming = (JNDINamingServiceConfig) config;
                naming.setEncryptionClass(CountingProvider.class.getName());
                naming.setPassword(credential);
            }
            Assert.assertEquals(1, CountingProvider.calls);
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    private static Object passwordSeenByConnector(String credential, String key) throws Exception {
        String previous = replaceEncryptorKey(key);
        try {
            DatabaseLogin login = new DatabaseLogin();
            CapturingConnector connector = new CapturingConnector();
            login.setConnector(connector);
            login.setUserName("sa");
            login.setPassword(credential);
            login.connectToDatasource(null, null);
            Assert.assertEquals(credential, connector.password);
            return login.getProperty("password");
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    private static String captureCommand(String[] args) {
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            JCEEncryptorCmd.main(args);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        } finally {
            System.setOut(original);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    private static ProbeResult runProbe(String systemPropertyKey, String probeArg, Map<String, String> env) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(javaBinary());
        if (systemPropertyKey != null) {
            command.add("-D" + SystemProperties.SECURITY_ENCRYPTOR_AES_KEY + "=" + systemPropertyKey);
        }
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add(JCEEncryptorExternalKeyTest.class.getName());
        command.add(probeArg);
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().putAll(env);
        builder.redirectErrorStream(true);
        Process process = builder.start();
        boolean finished = process.waitFor(30, TimeUnit.SECONDS);
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!finished) {
            process.destroyForcibly();
            Assert.fail("encryptor probe timed out: " + output);
        }
        return new ProbeResult(process.exitValue(), output);
    }

    private static String javaBinary() {
        File exe = new File(System.getProperty("java.home"), "bin/java.exe");
        if (exe.isFile()) {
            return exe.getAbsolutePath();
        }
        return new File(System.getProperty("java.home"), "bin/java").getAbsolutePath();
    }

    private static final class ProbeResult {
        private final int exitCode;
        private final String output;

        private ProbeResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }
    }

    /**
     * Records one clear password and returns a token so callers can be counted.
     * Implements the public Securable type, which is non-sealed.
     */
    public static final class CountingProvider implements org.eclipse.persistence.security.Securable {
        static int calls;
        private String saved;
        private final String token = randomHex(16);

        @Override
        public String encryptPassword(String clear) {
            calls++;
            saved = clear;
            return token;
        }

        @Override
        public String decryptPassword(String value) {
            return token.equals(value) ? saved : value;
        }
    }

    private static final class CapturingConnector implements Connector {
        private Object password;

        @Override
        public Object clone() {
            return this;
        }

        @Override
        public Connection connect(Properties properties, Session session) {
            password = properties.get("password");
            return null;
        }

        @Override
        public void toString(PrintWriter writer) {
        }

        @Override
        public String getConnectionDetails() {
            return "";
        }
    }

    private static String replaceEncryptorKey(String key) {
        String previous = System.getProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        if (key == null) {
            System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        } else {
            System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, key);
        }
        return previous;
    }

    private static void restoreEncryptorKey(String previous) {
        if (previous == null) {
            System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        } else {
            System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, previous);
        }
    }

    private static String differentAesKey(String other) {
        String key = randomAesKey();
        while (key.equals(other)) {
            key = randomAesKey();
        }
        return key;
    }

    private static String randomAesKey() {
        return randomHex(16);
    }

    private static String randomHex(int size) {
        byte[] value = new byte[size];
        new SecureRandom().nextBytes(value);
        return HexFormat.of().formatHex(value);
    }
}
