/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2025 Oracle and/or its affiliates. All rights reserved.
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
//     dminsky - initial API and implementation
package org.eclipse.persistence.testing.tests.junit.security;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.CipherOutputStream;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.DESKeySpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.security.JCEEncryptor;
import org.eclipse.persistence.internal.security.Securable;
import org.eclipse.persistence.tools.security.JCEEncryptorCmd;
import org.junit.Assert;
import org.junit.Test;

/**
 * Regression test suite for the EclipseLink reference implementation of the Securable interface
 * @author dminsky
 */
public class SecurableBackwardsCompatibilityTest {

    /**
     * A DES ECB payload built with a test key must not come back as plaintext.
     */
    @Test
    public void testStringDecryption_DES_ECB() throws Exception {
        String plainTextString = "welcome123_des_ecb";
        String testString = encryptString_DES_ECB(plainTextString);
        Assert.assertNotEquals("Strings should not match.", plainTextString, testString);
        assertCommandDoesNotOpen(testString, plainTextString);
    }

    /**
     * Test the decryption of a String encrypted with AES GCM.
     */
    @Test
    public void testStringDecryption_AES_GCM() throws Exception {
        String plainTextString = "welcome123_aes_gcm";
        String previous = replaceEncryptorKey(randomAesKey());
        try {
            Securable securable = new JCEEncryptor();
            String testString = securable.encryptPassword(plainTextString);
            Assert.assertNotEquals("Strings should not match.", plainTextString, testString);

            String decryptedString = securable.decryptPassword(testString);
            Assert.assertEquals("Strings should match.", plainTextString, decryptedString);
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    /**
     * Test the decryption of a String encrypted with AES GCM via JCEEncryptorCmd.
     */
    @Test
    public void testStringDecryption_AES_GCM_via_jceEncryptorCmd() throws Exception {
        String plainTextString = "welcome123_aes_gcm";
        String previous = replaceEncryptorKey(randomAesKey());
        try {
            Securable securable = new JCEEncryptor();
            String testString = securable.encryptPassword(plainTextString);
            Assert.assertNotEquals("Strings should not match.", plainTextString, testString);

            JCEEncryptorCmd jceEncryptorCmd = new JCEEncryptorCmd();
            String decryptedString = jceEncryptorCmd.decryptPassword(testString);

            Assert.assertEquals("Strings should match.", plainTextString, decryptedString);
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    /**
     * An AES CBC payload built with a test key must not come back as plaintext.
     */
    @Test
    public void testStringDecryption_AES_CBC() throws Exception {
        String plainTextString = "welcome123_aes_cbc";
        String testString = encryptString_AES_CBC(plainTextString);
        Assert.assertNotEquals("Strings should not match.", plainTextString, testString);
        assertCommandDoesNotOpen(testString, plainTextString);
    }

    /**
     * An AES ECB payload built with a test key must not come back as plaintext.
     */
    @Test
    public void testStringDecryption_AES_ECB() throws Exception {
        String plainTextString = "welcome123_aes_ecb";
        String testString = encryptString_AES_ECB(plainTextString);
        Assert.assertNotEquals("Strings should not match.", plainTextString, testString);
        assertCommandDoesNotOpen(testString, plainTextString);
    }

    /**
     * Test the decryption/processing of a plaintext String.
     */
    @Test
    public void testStringDecryption_PlainText() throws Exception {
        String plainTextString = "welcome123_plaintext";
        String previous = replaceEncryptorKey(randomAesKey());
        try {
            Securable securable = new JCEEncryptor();
            String decryptedString = securable.decryptPassword(plainTextString);
            Assert.assertEquals("Passwords should match.", plainTextString, decryptedString);

            decryptedString = securable.decryptPassword("sqltester");
            Assert.assertEquals("Passwords should match.", "sqltester", decryptedString);
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    /**
     * Test the decryption/processing of an empty String "".
     */
    @Test
    public void testEmptyStringParameterDecryption() throws Exception {
        String previous = replaceEncryptorKey(randomAesKey());
        try {
            Securable securable = new JCEEncryptor();
            String returnValue = securable.decryptPassword("");
            Assert.assertEquals("Empty string \"\" should be returned when decrypting a \"\" (empty string) value", "", returnValue);
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    /**
     * Test the decryption/processing of a null parameter.
     */
    @Test
    public void testNullParameterDecryption() throws Exception {
        Securable securable = new JCEEncryptor();
        String returnValue = securable.decryptPassword(null);
        Assert.assertNull("Null should be returned when decrypting a null value", returnValue);
    }

    /**
     * Test the encryption of a null parameter.
     */
    @Test
    public void testNullParameterEncryption() throws Exception {
        String previous = replaceEncryptorKey(randomAesKey());
        try {
            Securable securable = new JCEEncryptor();
            try {
                String returned = securable.encryptPassword(null);
                Assert.fail("encryptPassword(null) must throw, returned " + returned);
            } catch (ValidationException expected) {
                Assert.assertNotNull(expected);
            }
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    /**
     * Test the decryption of a String encrypted with AES ECB and let JCEEncryptor throw Exception
     */
    @Test
    public void testStringDecryptionDeprecatedAlgorithmWithException() throws Exception {
        ValidationException expectedException = ValidationException.errorDecryptingPasswordOldAlgorithm(null);
        String plainTextString = "welcome123_aes_ecb";
        String testString = encryptString_AES_ECB(plainTextString);
        Assert.assertNotEquals("Strings should not match.", plainTextString, testString);

        String previous = replaceEncryptorKey(randomAesKey());
        try {
            Securable securable = new JCEEncryptor();
            try {
                String returned = securable.decryptPassword(testString);
                Assert.fail("deprecated ciphertext must not decrypt, returned " + returned);
            } catch (ValidationException e) {
                Assert.assertTrue(e.getMessage().contains(expectedException.getMessage()));
            }
        } finally {
            restoreEncryptorKey(previous);
        }
    }

    private static void assertCommandDoesNotOpen(String payload, String plain) throws Exception {
        String previous = replaceEncryptorKey(randomAesKey());
        try {
            JCEEncryptorCmd jceEncryptorCmd = new JCEEncryptorCmd();
            try {
                String decrypted = jceEncryptorCmd.decryptPassword(payload);
                Assert.assertNotEquals("legacy payload must not open", plain, decrypted);
            } catch (ValidationException closed) {
                Assert.assertNotNull(closed);
            }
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

    private static String randomAesKey() {
        return HexFormat.of().formatHex(randomBytes(16));
    }

    private static byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    /*
     * Encrypt with a test-generated DES key. The product must not know this key.
     */
    private String encryptString_DES_ECB(String aString) throws Exception {
        Cipher cipher = Cipher.getInstance("DES/ECB/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeyFactory.getInstance("DES").generateSecret(new DESKeySpec(randomBytes(8))));
        return encryptObject(cipher, aString);
    }

    /*
     * Encrypt with a test-generated AES key and IV. The product must not know them.
     */
    private String encryptString_AES_CBC(String aString) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(randomBytes(16), "AES"), new IvParameterSpec(randomBytes(16)));
        return HexFormat.of().formatHex(cipher.doFinal(aString.getBytes(StandardCharsets.UTF_8)));
    }

    /*
     * Encrypt with a test-generated AES key. The product must not know this key.
     */
    private String encryptString_AES_ECB(String aString) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(randomBytes(16), "AES"));
        return encryptObject(cipher, aString);
    }

    private static String encryptObject(Cipher cipher, String value) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(new CipherOutputStream(baos, cipher))) {
            oos.writeObject(value);
        }
        return HexFormat.of().formatHex(baos.toByteArray());
    }
}
