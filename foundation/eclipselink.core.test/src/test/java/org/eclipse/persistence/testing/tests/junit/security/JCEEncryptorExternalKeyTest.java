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

import java.security.SecureRandom;
import java.util.HexFormat;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.security.JCEEncryptor;
import org.eclipse.persistence.internal.sessions.factories.model.login.DatabaseLoginConfig;
import org.eclipse.persistence.internal.security.Securable;
import org.eclipse.persistence.sessions.DatabaseLogin;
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
        byte[] key = new byte[16];
        new SecureRandom().nextBytes(key);
        return HexFormat.of().formatHex(key);
    }
}
