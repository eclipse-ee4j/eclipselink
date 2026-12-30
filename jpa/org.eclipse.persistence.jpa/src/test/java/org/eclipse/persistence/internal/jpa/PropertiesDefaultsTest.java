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
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceUnitTransactionType;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.SessionCustomizer;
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

    private final String name = "properties-defaults-" + UUID.randomUUID();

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

    @Entity
    public static class Value {
        @Id
        private int id;
    }
}
