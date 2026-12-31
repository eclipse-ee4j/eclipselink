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

import java.io.StringWriter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceUnitTransactionType;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.internal.jpa.deployment.JavaSECMPInitializer;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.logging.SessionLogEntry;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The defaults of {@link Properties} are not entries of the map, but they configure a persistence unit like the
 * properties themselves.
 */
public class PropertiesDefaultsTest {

    private static final String CUSTOMIZED = "customized";

    private static final String OLD_URL = "eclipselink.jdbc.url";
    private static final String OLD_BINDING = "eclipselink.bind-all-parameters";
    private static final String OLD_USER = "eclipselink.jdbc.user";

    private final String name = "properties-defaults-" + UUID.randomUUID();
    private final boolean inContainer = JavaSECMPInitializer.isInContainer();

    /** The container methods of the provider set it for the whole JVM. */
    @AfterEach
    public void restoreInContainer() {
        JavaSECMPInitializer.setIsInContainer(inContainer);
    }

    @Test
    public void mergeKeepsDefaultsOfBothMaps() {
        Properties target = withDefaults("target", "1");
        Properties source = withDefaults("source", "2");

        assertEquals(Map.of("target", "1", "source", "2"), EntityManagerFactoryProvider.mergeMaps(target, source));
        assertTrue(target.isEmpty());
        assertTrue(source.isEmpty());
    }

    @Test
    public void mergeKeepsNestedDefaults() {
        Properties middle = new Properties(withDefaults("outer", "1", "both", "outer"));
        middle.setProperty("both", "middle");

        assertEquals(Map.of("outer", "1", "both", "middle"),
                EntityManagerFactoryProvider.mergeMaps(null, new Properties(middle)));
    }

    @Test
    public void ownPropertyOverridesDefault() {
        Properties source = withDefaults("key", "default");
        source.setProperty("key", "own");

        assertEquals(Map.of("key", "own"), EntityManagerFactoryProvider.mergeMaps(null, source));
    }

    @Test
    public void defaultOfTargetOverridesPropertyOfSource() {
        Properties source = new Properties();
        source.setProperty("key", "source");

        assertEquals(Map.of("key", "target"),
                EntityManagerFactoryProvider.mergeMaps(withDefaults("key", "target"), source));
    }

    @Test
    public void mergeKeepsValuesWhichAreNotStrings() {
        Object value = new Object();
        Properties source = withDefaults("key", "default", "other", "1");
        source.put("key", value);
        source.put("number", 5);

        assertEquals(Map.of("key", value, "other", "1", "number", 5),
                EntityManagerFactoryProvider.mergeMaps(null, source));
    }

    @Test
    public void ownPropertyOverridesDefaultWithOldName() {
        Properties map = withDefaults(OLD_URL, "default", OLD_USER, "default");
        map.setProperty(PersistenceUnitProperties.JDBC_URL, "own");

        assertEquals(Map.of(PersistenceUnitProperties.JDBC_URL, "own", PersistenceUnitProperties.JDBC_USER, "default"),
                EntityManagerFactoryProvider.withDefaults(map));
    }

    @Test
    public void ownPropertyWithOldNameOverridesDefault() {
        Properties map = withDefaults(PersistenceUnitProperties.JDBC_URL, "default");
        map.setProperty(OLD_URL, "own");

        assertEquals(Map.of(OLD_URL, "own"), EntityManagerFactoryProvider.withDefaults(map));
    }

    @Test
    public void nestedDefaultsPreferTheCurrentName() {
        Properties middle = new Properties(withDefaults(OLD_URL, "outer"));
        middle.setProperty(PersistenceUnitProperties.JDBC_URL, "middle");

        assertEquals(Map.of(PersistenceUnitProperties.JDBC_URL, "middle"),
                EntityManagerFactoryProvider.withDefaults(new Properties(middle)));
    }

    @Test
    public void lastOldNameOfDefaultsWins() {
        assertEquals(Map.of(PersistenceUnitProperties.CONNECTION_POOL_MAX, "2"),
                EntityManagerFactoryProvider.withDefaults(withDefaults(
                        "eclipselink.read-connections.max", "2", "eclipselink.max-write-connections", "1")));
    }

    @Test
    public void targetOverridesOldNamesOfSource() {
        Map<Object, Object> target = Map.of(PersistenceUnitProperties.JDBC_URL, "target");

        assertEquals(target, EntityManagerFactoryProvider.mergeMaps(target, withDefaults(OLD_URL, "source")));
        assertEquals(target, EntityManagerFactoryProvider.mergeMaps(target, Map.of(OLD_URL, "source")));
    }

    @Test
    public void mapWithoutHiddenDefaultsIsNotCopied() {
        Map<String, Object> map = new HashMap<>();
        Properties overridden = withDefaults("key", "default");
        overridden.setProperty("key", "own");

        assertSame(map, EntityManagerFactoryProvider.withDefaults(map));
        assertSame(overridden, EntityManagerFactoryProvider.withDefaults(overridden));
        assertNull(EntityManagerFactoryProvider.withDefaults(null));
    }

    @Test
    public void containerUnitUsesDefaultsOfTheUnitInfo() {
        SEPersistenceUnitInfo info = unitInfo(unitDefaults());

        try (EntityManagerFactory factory = new PersistenceProvider().createContainerEntityManagerFactory(info, null)) {
            assertConfigured(factory);
        }
    }

    @Test
    public void containerUnitUsesDefaultsOfTheMap() {
        SEPersistenceUnitInfo info = unitInfo(new Properties());

        try (EntityManagerFactory factory =
                new PersistenceProvider().createContainerEntityManagerFactory(info, unitDefaults())) {
            assertConfigured(factory);
        }
    }

    @Test
    public void standaloneUnitUsesDefaultsOfTheUnitInfo() {
        Map<String, Object> map = new HashMap<>();
        map.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, unitInfo(unitDefaults()));

        try (EntityManagerFactory factory = new PersistenceProvider().createEntityManagerFactory(name, map)) {
            assertConfigured(factory);
        }
    }

    @Test
    public void standaloneUnitUsesDefaultsOfTheMap() {
        Properties map = unitDefaults();
        map.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, unitInfo(new Properties()));

        try (EntityManagerFactory factory = new PersistenceProvider().createEntityManagerFactory(name, map)) {
            assertConfigured(factory);
        }
    }

    @Test
    public void refreshUsesDefaultsOfTheMap() {
        Map<String, Object> map = new HashMap<>();
        map.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, unitInfo(new Properties()));
        map.put(PersistenceUnitProperties.SESSION_NAME, name);
        map.put(PersistenceUnitProperties.WEAVING, "false");

        try (EntityManagerFactory factory = new PersistenceProvider().createEntityManagerFactory(name, map)) {
            @SuppressWarnings({"unchecked", "rawtypes"})
            Map<String, Object> refresh = (Map) unitDefaults();
            JpaHelper.getEntityManagerFactory(factory).refreshMetadata(refresh);
            assertConfigured(factory);
        }
    }

    @Test
    public void providerInDefaultsIsChecked() {
        assertFalse(PersistenceProvider.checkForProviderProperty(
                withDefaults(PersistenceUnitProperties.PROVIDER, "org.example.OtherProvider")));
        assertNull(new PersistenceProvider().createEntityManagerFactory(name,
                withDefaults(PersistenceUnitProperties.PROVIDER, "org.example.OtherProvider")));
    }

    @Test
    public void compositeSettingsInDefaultsAreFound() {
        assertTrue(EntityManagerSetupImpl.isComposite(
                unitInfo(withDefaults(PersistenceUnitProperties.COMPOSITE_UNIT, "true"))));
        assertTrue(EntityManagerSetupImpl.mustBeCompositeMember(
                unitInfo(withDefaults(PersistenceUnitProperties.COMPOSITE_UNIT_MEMBER, "true"))));
    }

    @Test
    public void compositeForwardsValidationOnlyFromDefaults() {
        Map<String, Object> member = new HashMap<>();
        EntityManagerSetupImpl.overrideMemberProperties(member, EntityManagerFactoryProvider.withDefaults(
                withDefaults(PersistenceUnitProperties.VALIDATION_ONLY_PROPERTY, "false")));

        assertEquals(Map.of(PersistenceUnitProperties.VALIDATION_ONLY_PROPERTY, "false"), member);
    }

    @Test
    public void standaloneSchemaGenerationIgnoresLazyDeployment() {
        StringWriter script = new StringWriter();
        Properties map = schemaProperties(script);
        map.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, unitInfo(new Properties()));

        assertTrue(new PersistenceProvider().generateSchema(name, map));
        assertTrue(script.toString().contains("CREATE TABLE"), script.toString());
    }

    @Test
    public void containerSchemaGenerationIgnoresLazyDeployment() {
        StringWriter script = new StringWriter();

        new PersistenceProvider().generateSchema(unitInfo(new Properties()), schemaProperties(script));
        assertTrue(script.toString().contains("CREATE TABLE"), script.toString());
    }

    @Test
    public void enforcedTargetServerDoesNotUncoverDefault() {
        // The only default is overridden, so there is nothing to copy before the target server is removed.
        Properties map = withDefaults(PersistenceUnitProperties.TARGET_SERVER, "org.example.DefaultPlatform");
        map.setProperty(PersistenceUnitProperties.TARGET_SERVER, "org.example.OwnPlatform");
        assertTargetServerIgnored(map);
    }

    @Test
    public void enforcedTargetServerIgnoresDefaultWithOldName() {
        assertTargetServerIgnored(withDefaults("eclipselink.server.platform.class.name", "org.example.DefaultPlatform"));
    }

    private void assertTargetServerIgnored(Properties map) {
        String previous = System.getProperty(SystemProperties.ENFORCE_TARGET_SERVER);
        System.setProperty(SystemProperties.ENFORCE_TARGET_SERVER, "true");
        try (EntityManagerFactory factory =
                new PersistenceProvider().createContainerEntityManagerFactory(unitInfo(unitDefaults()), map)) {
            assertConfigured(factory);
        } finally {
            if (previous == null) {
                System.clearProperty(SystemProperties.ENFORCE_TARGET_SERVER);
            } else {
                System.setProperty(SystemProperties.ENFORCE_TARGET_SERVER, previous);
            }
        }
    }

    @Test
    public void oldNameInDefaultsOfStandaloneMapIsLogged() {
        Properties map = withDefaults(OLD_BINDING, "true");
        map.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, unitInfo(loggedUnit()));
        try (EntityManagerFactory factory = new PersistenceProvider().createEntityManagerFactory(name, map)) {
            assertOldNameLogged(factory);
        }
    }

    @Test
    public void oldNameInDefaultsOfContainerMapIsLogged() {
        try (EntityManagerFactory factory = new PersistenceProvider().createContainerEntityManagerFactory(
                unitInfo(loggedUnit()), withDefaults(OLD_BINDING, "true"))) {
            assertOldNameLogged(factory);
        }
    }

    @Test
    public void oldNameInDefaultsOfUnitInfoIsLogged() {
        Properties defaults = loggedUnit();
        defaults.setProperty(OLD_BINDING, "true");
        try (EntityManagerFactory factory = new PersistenceProvider().createContainerEntityManagerFactory(
                unitInfo(new Properties(defaults)), Map.of())) {
            assertOldNameLogged(factory);
        }
    }

    @Test
    public void oldNameInDefaultsOfRefreshIsLogged() {
        try (EntityManagerFactory factory = new PersistenceProvider().createContainerEntityManagerFactory(
                unitInfo(loggedUnit()), Map.of())) {
            JpaHelper.getEntityManagerFactory(factory).getDatabaseSession();
            assertEquals(List.of(), Log.MESSAGES);
            @SuppressWarnings({"unchecked", "rawtypes"})
            Map<String, Object> map = (Map) withDefaults(OLD_BINDING, "true");
            JpaHelper.getEntityManagerFactory(factory).refreshMetadata(map);
            assertOldNameLogged(factory);
        }
    }

    @Test
    public void overriddenOldNameInDefaultsIsNotLogged() {
        Properties map = withDefaults(OLD_BINDING, "true");
        map.setProperty(PersistenceUnitProperties.JDBC_BIND_PARAMETERS, "true");
        try (EntityManagerFactory factory = new PersistenceProvider().createContainerEntityManagerFactory(
                unitInfo(loggedUnit()), map)) {
            JpaHelper.getEntityManagerFactory(factory).getDatabaseSession();
            assertEquals(List.of(), Log.MESSAGES);
        }
    }

    private Properties loggedUnit() {
        Log.MESSAGES.clear();
        Properties unit = new Properties();
        unitDefaults().stringPropertyNames().forEach(key -> unit.setProperty(key, unitDefaults().getProperty(key)));
        unit.setProperty(PersistenceUnitProperties.LOGGING_LOGGER, Log.class.getName());
        unit.setProperty(PersistenceUnitProperties.LOGGING_LEVEL, "INFO");
        return unit;
    }

    /** Once for each of predeploy and deploy, as for a direct entry. */
    private static void assertOldNameLogged(EntityManagerFactory factory) {
        JpaHelper.getEntityManagerFactory(factory).getDatabaseSession();
        String message = PersistenceUnitProperties.JDBC_BIND_PARAMETERS + " " + OLD_BINDING;
        assertEquals(List.of(message, message), Log.MESSAGES);
    }

    /** Scripts do not need a database. */
    private static Properties schemaProperties(StringWriter script) {
        Properties map = withDefaults(PersistenceUnitProperties.DEPLOY_ON_STARTUP, "false");
        map.setProperty(PersistenceUnitProperties.WEAVING, "false");
        map.setProperty(PersistenceUnitProperties.SCHEMA_DATABASE_PRODUCT_NAME, "H2");
        map.setProperty(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_ACTION,
                PersistenceUnitProperties.SCHEMA_GENERATION_CREATE_ACTION);
        map.put(PersistenceUnitProperties.SCHEMA_GENERATION_SCRIPTS_CREATE_TARGET, script);
        return map;
    }

    private void assertConfigured(EntityManagerFactory factory) {
        Session session = JpaHelper.getEntityManagerFactory(factory).getDatabaseSession();
        assertEquals(name, session.getName());
        assertEquals("true", session.getProperty(CUSTOMIZED));
        assertEquals("value", factory.getProperties().get("example.property"));
    }

    /** Validation only does not need a database. */
    private Properties unitDefaults() {
        return withDefaults(
                PersistenceUnitProperties.SESSION_NAME, name,
                PersistenceUnitProperties.SESSION_CUSTOMIZER, Customizer.class.getName(),
                PersistenceUnitProperties.VALIDATION_ONLY_PROPERTY, "true",
                PersistenceUnitProperties.WEAVING, "false",
                "example.property", "value");
    }

    private static Properties withDefaults(String... entries) {
        Properties defaults = new Properties();
        for (int i = 0; i < entries.length; i += 2) {
            defaults.setProperty(entries[i], entries[i + 1]);
        }
        return new Properties(defaults);
    }

    private SEPersistenceUnitInfo unitInfo(Properties properties) {
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName(name);
        info.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        info.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        info.setClassLoader(Value.class.getClassLoader());
        info.setNewTempClassLoader(Value.class.getClassLoader());
        info.setPersistenceUnitRootUrl(Value.class.getProtectionDomain().getCodeSource().getLocation());
        info.setManagedClassNames(List.of(Value.class.getName()));
        info.setExcludeUnlistedClasses(true);
        info.setProperties(properties);
        return info;
    }

    public static class Customizer implements SessionCustomizer {
        @Override
        public void customize(Session session) {
            session.setProperty(CUSTOMIZED, "true");
        }
    }

    /** Keeps the names in the messages about old property names. */
    public static class Log extends DefaultSessionLog {
        static final List<String> MESSAGES = new CopyOnWriteArrayList<>();

        @Override
        public void log(SessionLogEntry entry) {
            if ("deprecated_property".equals(entry.getMessage())) {
                MESSAGES.add(entry.getParameters()[0] + " " + entry.getParameters()[1]);
            }
        }
    }

    @Entity
    public static class Value {
        @Id
        private int id;
    }
}
