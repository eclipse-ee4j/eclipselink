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
import org.eclipse.persistence.internal.security.Securable;
import org.junit.After;
import org.junit.Assert;
import org.junit.Test;

/**
 * Database-free checks that password encryption uses a caller-supplied AES key.
 */
public class JCEEncryptorExternalKeyTest {

    @After
    public void clearEncryptorKey() {
        System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
    }

    @Test
    public void roundTripUsesTheExternalKey() throws Exception {
        String plain = "round-trip-password";
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, randomAesKey());
        try {
            Securable encryptor = new JCEEncryptor();
            String encrypted = encryptor.encryptPassword(plain);
            Assert.assertNotEquals(plain, encrypted);
            Assert.assertEquals(plain, encryptor.decryptPassword(encrypted));
        } finally {
            System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        }
    }

    @Test
    public void encryptThrowsWhenKeyPropertyIsUnset() throws Exception {
        System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        try {
            Securable encryptor = new JCEEncryptor();
            encryptor.encryptPassword("needs-a-key");
            Assert.fail("encrypt must throw when the key property is unset");
        } catch (ValidationException expected) {
            Assert.assertNotNull(expected);
        } finally {
            System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        }
    }

    @Test
    public void decryptThrowsWhenKeyPropertyIsUnset() throws Exception {
        String plain = "decrypt-needs-a-key";
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, randomAesKey());
        String encrypted;
        try {
            encrypted = new JCEEncryptor().encryptPassword(plain);
        } finally {
            System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        }
        try {
            new JCEEncryptor().decryptPassword(encrypted);
            Assert.fail("decrypt must throw when the key property is unset");
        } catch (ValidationException expected) {
            Assert.assertNotNull(expected);
        } finally {
            System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        }
    }

    @Test
    public void ciphertextDoesNotDecryptUnderADifferentKey() throws Exception {
        String plain = "not-the-other-key";
        String keyA = randomAesKey();
        String keyB = differentAesKey(keyA);
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, keyA);
        String encrypted;
        try {
            encrypted = new JCEEncryptor().encryptPassword(plain);
        } finally {
            System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        }
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, keyB);
        try {
            Securable encryptor = new JCEEncryptor();
            try {
                String decrypted = encryptor.decryptPassword(encrypted);
                Assert.assertNotEquals("ciphertext must not open under a different key", plain, decrypted);
            } catch (ValidationException differentKey) {
                Assert.assertNotNull(differentKey);
            }
        } finally {
            System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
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
