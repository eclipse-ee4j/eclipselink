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
package org.eclipse.persistence.jpa.test.basic;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnitTransactionType;
import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.security.JCEEncryptor;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.security.Securable;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * A per-EntityManager user must connect as that user. An encrypted password is
 * decrypted. A clear hexadecimal password stays clear when no external key is set.
 */
public class TestEntityManagerCredentialOverride {
    private static final String HEX_PASSWORD = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String KEY = SystemProperties.SECURITY_ENCRYPTOR_AES_KEY;

    private static String url;
    private static String previousKey;

    @BeforeClass
    public static void database() throws Exception {
        previousKey = System.getProperty(KEY);
        System.clearProperty(KEY);
        Class.forName("org.h2.Driver");
        String databaseName = "em-cred-" + UUID.randomUUID();
        url = "jdbc:h2:mem:" + databaseName;
        try (Connection connection = DriverManager.getConnection(url + ";DB_CLOSE_DELAY=-1", "sa", "");
                Statement statement = connection.createStatement()) {
            statement.execute("CREATE USER CLEAR_USER PASSWORD 'clear-secret'");
            statement.execute("CREATE USER HEX_USER PASSWORD '" + HEX_PASSWORD + "'");
            statement.execute("CREATE USER JCE_USER PASSWORD 'jce-secret'");
            statement.execute("CREATE USER CUSTOM_USER PASSWORD 'custom-secret'");
        }
        try (Connection check = DriverManager.getConnection(url, "CLEAR_USER", "clear-secret")) {
            Assert.assertEquals("CLEAR_USER", current(check));
        }
    }

    private static String current(Connection connection) throws Exception {
        try (var results = connection.createStatement().executeQuery("SELECT CURRENT_USER()")) {
            results.next();
            return results.getString(1);
        }
    }

    @AfterClass
    public static void restoreKey() {
        if (previousKey == null) {
            System.clearProperty(KEY);
        } else {
            System.setProperty(KEY, previousKey);
        }
    }

    @Test(timeout = 20000)
    public void clearPasswordConnectsAsTheOverrideUser() {
        assertConnectedUser("clear-user", "CLEAR_USER", "clear-secret", null);
    }

    @Test(timeout = 20000)
    public void hexadecimalPasswordStaysClearWhenNoExternalKeyIsSet() {
        assertConnectedUser("hex-user", "HEX_USER", HEX_PASSWORD, null);
    }

    @Test(timeout = 20000)
    public void encryptedPasswordConnectsWithTheDefaultEncryptor() throws Exception {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        String key = HexFormat.of().formatHex(raw);
        System.setProperty(KEY, key);
        try {
            String encrypted = new JCEEncryptor().encryptPassword("jce-secret");
            assertConnectedUser("jce-user", "JCE_USER", encrypted, null);
        } finally {
            System.clearProperty(KEY);
        }
    }

    @Test(timeout = 20000)
    public void encryptedPasswordConnectsWithACustomEncryptor() {
        assertConnectedUser("custom-user", "CUSTOM_USER", "enc:custom-secret", PrefixEncryptor.class.getName());
    }

    @Test(timeout = 20000)
    public void setPropertyConnectsAsTheOverrideUser() {
        try (EntityManagerFactory factory = factory("set-property", null)) {
            EntityManager manager = factory.createEntityManager();
            try {
                manager.setProperty(EntityManagerProperties.JDBC_USER, "CLEAR_USER");
                manager.setProperty(EntityManagerProperties.JDBC_PASSWORD, "clear-secret");
                Assert.assertEquals("CLEAR_USER", currentUser(manager));
            } finally {
                manager.close();
            }
        }
    }

    @Test(timeout = 20000)
    public void legacyPropertyNamesConnectAsTheOverrideUser() {
        Map<String, Object> override = new HashMap<>();
        override.put("eclipselink.jdbc.user", "CLEAR_USER");
        override.put("eclipselink.jdbc.password", "clear-secret");
        try (EntityManagerFactory factory = factory("legacy-names", null)) {
            try (EntityManager manager = factory.createEntityManager(override)) {
                Assert.assertEquals("CLEAR_USER", currentUser(manager));
            }
        }
    }

    private static void assertConnectedUser(String name, String user, String password, String encryptor) {
        try (EntityManagerFactory factory = factory(name, encryptor)) {
            Map<String, Object> override = new HashMap<>();
            override.put(EntityManagerProperties.JDBC_USER, user);
            override.put(EntityManagerProperties.JDBC_PASSWORD, password);
            try (EntityManager manager = factory.createEntityManager(override)) {
                Assert.assertEquals(user, currentUser(manager));
            }
        }
    }

    private static String currentUser(EntityManager manager) {
        manager.getTransaction().begin();
        try {
            return String.valueOf(manager.createNativeQuery("SELECT CURRENT_USER()").getSingleResult());
        } finally {
            manager.getTransaction().rollback();
        }
    }

    private static EntityManagerFactory factory(String name, String encryptor) {
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName(name);
        info.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        info.setPersistenceXMLSchemaVersion("4.0");
        info.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        info.setClassLoader(TestEntityManagerCredentialOverride.class.getClassLoader());
        info.setNewTempClassLoader(TestEntityManagerCredentialOverride.class.getClassLoader());
        info.setPersistenceUnitRootUrl(TestEntityManagerCredentialOverride.class.getProtectionDomain().getCodeSource().getLocation());
        info.setExcludeUnlistedClasses(true);
        Properties unit = new Properties();
        unit.setProperty(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver");
        unit.setProperty(PersistenceUnitProperties.JDBC_URL, url);
        unit.setProperty(PersistenceUnitProperties.JDBC_USER, "sa");
        unit.setProperty(PersistenceUnitProperties.JDBC_PASSWORD, "");
        unit.setProperty(PersistenceUnitProperties.WEAVING, "false");
        unit.setProperty(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        unit.setProperty(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_NONE_ACTION);
        unit.setProperty(PersistenceUnitProperties.SESSION_CUSTOMIZER, AllowDirectConnections.class.getName());
        if (encryptor != null) {
            unit.setProperty(PersistenceUnitProperties.LOGIN_ENCRYPTOR, encryptor);
        }
        info.setProperties(unit);
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info);
        for (String propertyName : unit.stringPropertyNames()) {
            properties.put(propertyName, unit.getProperty(propertyName));
        }
        return new PersistenceProvider().createEntityManagerFactory(name, properties);
    }

    public static final class AllowDirectConnections implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            ((ServerSession) session).setMaxNumberOfNonPooledConnections(ServerSession.NO_MAX);
        }
    }

    public static final class PrefixEncryptor implements Securable {
        @Override
        public String encryptPassword(String password) {
            return "enc:" + password;
        }

        @Override
        public String decryptPassword(String encryptedPassword) {
            if (encryptedPassword != null && encryptedPassword.startsWith("enc:")) {
                return encryptedPassword.substring(4);
            }
            return encryptedPassword;
        }
    }
}
