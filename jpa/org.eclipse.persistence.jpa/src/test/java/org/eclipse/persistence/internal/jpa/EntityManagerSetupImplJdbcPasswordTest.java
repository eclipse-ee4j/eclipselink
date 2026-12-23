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
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.security.Securable;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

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

    private static String passwordAfterUpdateLogins(String password, String encryptor) {
        EntityManagerSetupImpl setup = new EntityManagerSetupImpl("jdbc-password", "jdbc-password");
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName("jdbc-password");
        setup.persistenceUnitInfo = info;
        DatabaseLogin login = new DatabaseLogin();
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
