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
package org.eclipse.persistence.sessions;

import java.security.SecureRandom;
import java.util.HexFormat;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.security.Securable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PreLoginEncryptorSwitchTest {
    private static final String USER = "app";
    private static final String PASSWORD = "secret";
    private String previousKey;

    @AfterEach
    void restoreKey() {
        if (previousKey == null) {
            System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        } else {
            System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, previousKey);
        }
    }

    @Test
    void preLoginSwitchesDefaultProviderToCustom() {
        previousKey = System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, randomAesKey());
        login(null, MarkB.class.getName());
    }

    @Test
    void preLoginSwitchesCustomProviderToAnother() {
        previousKey = System.getProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
        login(MarkA.class.getName(), MarkB.class.getName());
    }

    private static void login(String initialClass, String preLoginClass) {
        DatabaseLogin login = new DatabaseLogin();
        login.setDriverClassName("org.h2.Driver");
        login.setDatabaseURL("jdbc:h2:mem:prelogin-" + preLoginClass + ";USER=" + USER + ";PASSWORD=" + PASSWORD);
        if (initialClass != null) {
            login.setEncryptionClassName(initialClass);
        }
        DatabaseSessionImpl session = new DatabaseSessionImpl(login);
        session.getEventManager().addListener(new SessionEventAdapter() {
            @Override
            public void preLogin(SessionEvent event) {
                ((DatasourceLogin) event.getSession().getDatasourceLogin()).setEncryptionClassName(preLoginClass);
            }
        });
        session.login(USER, PASSWORD);
        session.logout();
    }

    private static String randomAesKey() {
        byte[] key = new byte[16];
        new SecureRandom().nextBytes(key);
        return HexFormat.of().formatHex(key);
    }

    public static final class MarkA extends Mark {
        public MarkA() {
            super("A:");
        }
    }

    public static final class MarkB extends Mark {
        public MarkB() {
            super("B:");
        }
    }

    public abstract static class Mark implements Securable {
        private final String prefix;

        Mark(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public String encryptPassword(String password) {
            return prefix + password;
        }

        @Override
        public String decryptPassword(String encryptedPassword) {
            if (encryptedPassword == null || !encryptedPassword.startsWith(prefix)) {
                throw new IllegalArgumentException("provider cannot read the stored password");
            }
            return encryptedPassword.substring(prefix.length());
        }
    }
}
