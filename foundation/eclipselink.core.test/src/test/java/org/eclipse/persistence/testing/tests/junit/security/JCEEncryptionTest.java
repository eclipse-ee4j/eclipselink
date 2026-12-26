/*
 * Copyright (c) 1998, 2021 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
package org.eclipse.persistence.testing.tests.junit.security;

import java.security.SecureRandom;
import java.util.HexFormat;

import org.junit.Assert;
import org.junit.Test;
import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.internal.security.Securable;
import org.eclipse.persistence.internal.helper.ConversionManager;

/**
 * Test the actual JCE encryption and decryption with a caller-supplied AES key.
 *
 * A warning will be issued if JCE could not be found, that is, we couldn't
 * instantiate a JCE object through the conversion manager.
 *
 * @author Guy Pelletier
 */
public class JCEEncryptionTest {

    @Test
    public void test() {
        String toEncrypt = "testString";
        String previous = System.getProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, randomAesKey());
        try {
            Securable encryptor = convertToEncryptionObject("org.eclipse.persistence.internal.security.JCEEncryptor");
            Assert.assertNotNull("JCE object could not be created.", encryptor);
            String encrypted = encryptor.encryptPassword(toEncrypt);
            Assert.assertNotEquals(toEncrypt, encrypted);
            String decrypted = encryptor.decryptPassword(encrypted);
            Assert.assertEquals("The JCE encryption --> decryption failed", toEncrypt, decrypted);
            Assert.assertEquals("sqltester", encryptor.decryptPassword("sqltester"));
            Assert.assertEquals("", encryptor.decryptPassword(""));
        } finally {
            if (previous == null) {
                System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
            } else {
                System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, previous);
            }
        }
    }

    private static String randomAesKey() {
        byte[] key = new byte[16];
        new SecureRandom().nextBytes(key);
        return HexFormat.of().formatHex(key);
    }

    /**
     * Convert a String into a Securable object
     * Class name must be fully qualified, eg. org.eclipse.persistence.internal.security.JCEEncryptor
     */
    private Securable convertToEncryptionObject(String encryptionClassName) {
        try {
            ConversionManager cm = ConversionManager.getDefaultManager();
            Class<?> securableClass = cm.convertObject(encryptionClassName, Class.class);
            return (Securable)securableClass.getConstructor().newInstance();
        } catch (Throwable e) {
            return null;
        }
    }
}
