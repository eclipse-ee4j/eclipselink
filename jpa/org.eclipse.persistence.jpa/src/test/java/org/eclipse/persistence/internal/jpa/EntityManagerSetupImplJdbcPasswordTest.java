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
package org.eclipse.persistence.internal.jpa;

import java.util.HashMap;
import java.util.Map;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.security.Securable;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EntityManagerSetupImplJdbcPasswordTest {
    private static final String HEX_64 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String HEX_24 = "0123456789abcdef01234567";

    @Test
    void longHexJdbcPasswordStaysClearWhenNoExternalKeyIsSet() {
        assertEquals(HEX_64, passwordAfterUpdateLogins(HEX_64, null));
    }

    @Test
    void shortHexJdbcPasswordStaysClearWhenNoExternalKeyIsSet() {
        assertEquals(HEX_24, passwordAfterUpdateLogins(HEX_24, null));
    }

    @Test
    void customEncryptorStillDecryptsWhenNoExternalKeyIsSet() {
        EchoEncryptor.decrypts = 0;
        assertEquals("secret", passwordAfterUpdateLogins("secret", EchoEncryptor.class.getName()));
        assertEquals(1, EchoEncryptor.decrypts);
    }

    @Test
    void changingTheProviderOnAnInitializedLoginUsesTheNewProvider() {
        EchoEncryptor.decrypts = 0;
        DatabaseLogin login = new DatabaseLogin();
        login.setPassword("initial");
        passwordAfterUpdateLogins("replacement", EchoEncryptor.class.getName(), login);
        assertEquals(1, EchoEncryptor.decrypts);
    }

    @Test
    void rejectedKeyDoesNotRevealPoolPassword() {
        String clear = "Synthetic" + java.util.UUID.randomUUID();
        var setup = new EntityManagerSetupImpl("pool", "pool");
        var server = new ServerSession(new DatabaseLogin());
        setup.session = server;
        var log = new java.io.StringWriter();
        server.setLog(log);
        String previous = System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, "invalid");
        try {
            var failure = assertThrows(ValidationException.class, () -> setup.updateConnectionSettings(server,
                    Map.of(PersistenceUnitProperties.CONNECTION_POOL + "read.password", clear)));
            var trace = new java.io.StringWriter();
            failure.printStackTrace(new java.io.PrintWriter(trace));
            assertFalse(trace.toString().contains(clear));
            assertFalse(log.toString().contains(clear));
        } finally {
            if (previous == null) {
                System.clearProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY);
            } else {
                System.setProperty(SystemProperties.SECURITY_ENCRYPTOR_AES_KEY, previous);
            }
        }
    }

    private static String passwordAfterUpdateLogins(String password, String encryptor) {
        return passwordAfterUpdateLogins(password, encryptor, new DatabaseLogin());
    }

    private static String passwordAfterUpdateLogins(String password, String encryptor, DatabaseLogin login) {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("jdbc-password", "jdbc-password");
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName("jdbc-password");
        setup.persistenceUnitInfo = info;
        setup.session = new DatabaseSessionImpl(login);
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.JDBC_PASSWORD, password);
        if (encryptor != null) {
            properties.put(PersistenceUnitProperties.LOGIN_ENCRYPTOR, encryptor);
        }
        setup.updateLogins(properties);
        return login.getPassword();
    }

    public static final class EchoEncryptor implements Securable {
        static int decrypts;

        @Override
        public String encryptPassword(String password) {
            return password;
        }

        @Override
        public String decryptPassword(String encryptedPassword) {
            decrypts++;
            return encryptedPassword;
        }
    }
}
