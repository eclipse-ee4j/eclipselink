/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2008, 2025 Oracle and/or its affiliates. All rights reserved.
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
//     Chris Delahunt
//       - Bug 318187 - NegativeArraySizeException on JCEEncryptor.decryptPassword()
package org.eclipse.persistence.testing.tests.junit.security;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.internal.security.JCEEncryptor;
import org.junit.Assert;
import org.junit.Test;

/**
 * Test fix for 318187: many threads decrypt the same password with one {@link JCEEncryptor}.
 */
public class ConcurrentDecryptionTest {

    private static final int THREAD_COUNT = 100;
    /** How long the threads decrypt, which is enough for the error to occur. */
    private static final long RUN_MILLIS = 2000;
    private static final String PASSWORD = "test1";

    @Test
    public void test() throws Exception {
        String previous = System.getProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, randomAesKey());
        try {
            JCEEncryptor encryptor = new JCEEncryptor();
            String encryptedPassword = encryptor.encryptPassword(PASSWORD);
            AtomicReference<Throwable> error = new AtomicReference<>();
            long end = System.currentTimeMillis() + RUN_MILLIS;
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < THREAD_COUNT; i++) {
                threads.add(new Thread(() -> {
                    try {
                        while (System.currentTimeMillis() < end && error.get() == null) {
                            Assert.assertEquals(PASSWORD, encryptor.decryptPassword(encryptedPassword));
                        }
                    } catch (Throwable e) {
                        error.compareAndSet(null, e);
                    }
                }, "Decryption " + i));
            }
            threads.forEach(Thread::start);
            for (Thread thread : threads) {
                thread.join();
            }
            if (error.get() != null) {
                throw new AssertionError("error encountered: " + error.get(), error.get());
            }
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
}
