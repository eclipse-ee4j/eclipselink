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
package org.eclipse.persistence.jpa.readonly;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.QueryHint;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.ReadOnly;
import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.ExclusiveConnectionMode;
import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.internal.jpa.EntityManagerImpl;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Read-only access through an entity manager of a composite persistence unit whose two members use different
 * databases. Unless noted, each case runs with an entity manager created without properties and with composite unit
 * properties.
 */
public class TestReadOnlySessionCompositeUnit {
    private static final String MEMBER_PROPERTY = "test.member.property";

    private final String countries = "read-only-countries-" + UUID.randomUUID();
    private final String cities = "read-only-cities-" + UUID.randomUUID();
    private Path jar;
    private Connection countryDatabase;
    private Connection cityDatabase;
    private EntityManagerFactory emf;

    @Before
    public void createUnit() throws Exception {
        countryDatabase = DriverManager.getConnection(url(countries), "sa", "");
        cityDatabase = DriverManager.getConnection(url(cities), "sa", "");
        execute(countryDatabase, "create table RO_CU_COUNTRY (ID integer primary key, NAME varchar(255))",
                "insert into RO_CU_COUNTRY values (1, 'country')");
        execute(cityDatabase, "create table RO_CU_CITY (ID integer primary key, NAME varchar(255))",
                "insert into RO_CU_CITY values (2, 'city')");

        jar = Files.createTempFile("read-only-members-", ".jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("META-INF/persistence.xml"));
            output.write(("""
                    <persistence xmlns="https://jakarta.ee/xml/ns/persistence"
                                 xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                                 xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence https://jakarta.ee/xml/ns/persistence/persistence_4_0.xsd"
                                 version="4.0">
                    """ + member(countries, Country.class) + member(cities, City.class) + "</persistence>")
                    .getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }

        Map<String, Object> properties = new HashMap<>();
        SEPersistenceUnitInfo info = compositeUnit(jar.toUri().toURL());
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info);
        properties.put(PersistenceUnitProperties.COMPOSITE_UNIT, "true");
        properties.put(PersistenceUnitProperties.WEAVING, "false");
        properties.put(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        properties.put(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES,
                Map.of(countries, databaseProperties(countries), cities, databaseProperties(cities)));
        emf = Persistence.createEntityManagerFactory(info.getPersistenceUnitName(), properties);
    }

    @After
    public void closeUnit() throws Exception {
        try {
            if (emf != null) {
                emf.close();
            }
        } finally {
            if (jar != null) {
                Files.deleteIfExists(jar);
            }
            countryDatabase.close();
            cityDatabase.close();
        }
    }

    @Test
    public void readOnlySessionWithoutProperties() {
        try (EntityManager em = emf.createEntityManager()) {
            SessionBroker session = readOnlySession(em);
            assertNull(session.getSessionForName(countries).getProperty(MEMBER_PROPERTY));
            assertNull(session.getSessionForName(cities).getProperty(MEMBER_PROPERTY));
        }
    }

    @Test
    public void readOnlySessionWithCompositeUnitProperties() {
        try (EntityManager em = emf.createEntityManager(compositeUnitProperties())) {
            SessionBroker session = readOnlySession(em);
            assertEquals("countries", session.getSessionForName(countries).getProperty(MEMBER_PROPERTY));
            assertEquals("cities", session.getSessionForName(cities).getProperty(MEMBER_PROPERTY));
        }
    }

    @Test
    public void readOnlyQueryWithoutProperties() {
        try (EntityManager em = emf.createEntityManager()) {
            assertReadOnlyQueries(em, "city");
        }
    }

    @Test
    public void readOnlyQueryWithCompositeUnitProperties() {
        try (EntityManager em = emf.createEntityManager(compositeUnitProperties())) {
            assertReadOnlyQueries(em, "city");
        }
    }

    @Test
    public void findReadOnlyEntityWithoutProperties() {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("country", em.find(Country.class, 1).name);
            assertFindReadOnlyEntity(em);
        }
    }

    @Test
    public void findReadOnlyEntityWithCompositeUnitProperties() {
        try (EntityManager em = emf.createEntityManager(compositeUnitProperties())) {
            assertFindReadOnlyEntity(em);
        }
    }

    /** The entity manager replaces the database of one member, the other member keeps its own. */
    @Test
    public void readOnlySessionUsesConnectionPropertiesOfMember() throws Exception {
        String other = "read-only-other-cities-" + UUID.randomUUID();
        try (Connection otherDatabase = DriverManager.getConnection(url(other), "sa", "")) {
            execute(otherDatabase, "create table RO_CU_CITY (ID integer primary key, NAME varchar(255))",
                    "insert into RO_CU_CITY values (3, 'other city')");
            Map<String, Object> cityProperties = Map.of(PersistenceUnitProperties.JDBC_URL, url(other),
                    EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always);
            try (EntityManager em = emf.createEntityManager(
                    Map.of(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES, Map.of(cities, cityProperties)))) {
                SessionBroker session = readOnlySession(em);
                assertTrue(((ClientSession) session.getSessionForName(cities)).getConnectionPolicy().isExclusiveAlways());
                assertFalse(((ClientSession) session.getSessionForName(countries)).getConnectionPolicy().isExclusiveAlways());
                assertReadOnlyQueries(em, "other city");
            }
        }
    }

    private static SessionBroker readOnlySession(EntityManager em) {
        EntityManagerImpl implementation = em.unwrap(EntityManagerImpl.class);
        SessionBroker session = (SessionBroker) implementation.getReadOnlySession();
        assertTrue(session.isClientSessionBroker());
        assertSame(session, implementation.getReadOnlySession());
        assertNoPersistenceContext(em);
        return session;
    }

    /** The hint is part of the named queries, because setHint itself starts a persistence context. */
    private static void assertReadOnlyQueries(EntityManager em, String city) {
        assertEquals("country", em.createNamedQuery("ReadOnlyUnitCountry.all", Country.class).getSingleResult().name);
        assertEquals(city, em.createNamedQuery("ReadOnlyUnitCity.all", City.class).getSingleResult().name);
        assertNoPersistenceContext(em);
    }

    /** Find without explicit find properties starts a persistence context if the entity manager has properties. */
    private static void assertFindReadOnlyEntity(EntityManager em) {
        Country country = em.find(Country.class, 1, LockModeType.NONE, Map.of());
        assertNotNull(country);
        assertEquals("country", country.name);
        assertNull(em.find(Country.class, 99, LockModeType.NONE, Map.of()));
        assertNoPersistenceContext(em);
    }

    /** With an active persistence context its client session is used, and the read-only session is never created. */
    private static void assertNoPersistenceContext(EntityManager em) {
        assertFalse(em.unwrap(EntityManagerImpl.class).hasActivePersistenceContext());
    }

    private Map<String, Object> compositeUnitProperties() {
        return Map.of(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES,
                Map.of(countries, Map.of(MEMBER_PROPERTY, "countries"), cities, Map.of(MEMBER_PROPERTY, "cities")));
    }

    private static String url(String member) {
        return "jdbc:h2:mem:" + member;
    }

    private static Map<String, Object> databaseProperties(String member) {
        return Map.of(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver",
                PersistenceUnitProperties.JDBC_URL, url(member),
                PersistenceUnitProperties.JDBC_USER, "sa",
                PersistenceUnitProperties.JDBC_PASSWORD, "");
    }

    private static String member(String name, Class<?> entity) {
        return """
                <persistence-unit name="%s" transaction-type="RESOURCE_LOCAL">
                    <provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>
                    <class>%s</class>
                    <exclude-unlisted-classes>true</exclude-unlisted-classes>
                    <validation-mode>NONE</validation-mode>
                    <properties><property name="eclipselink.composite-unit.member" value="true"/></properties>
                </persistence-unit>
                """.formatted(name, entity.getName());
    }

    private static SEPersistenceUnitInfo compositeUnit(URL members) {
        Class<?> owner = TestReadOnlySessionCompositeUnit.class;
        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName("read-only-composite-" + UUID.randomUUID());
        info.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        info.setPersistenceXMLSchemaVersion("4.0");
        info.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        info.setClassLoader(owner.getClassLoader());
        info.setNewTempClassLoader(owner.getClassLoader());
        info.setPersistenceUnitRootUrl(owner.getProtectionDomain().getCodeSource().getLocation());
        info.setExcludeUnlistedClasses(true);
        info.setJarFileUrls(List.of(members));
        info.setProperties(new Properties());
        info.getProperties().put(PersistenceUnitProperties.COMPOSITE_UNIT, "true");
        return info;
    }

    private static void execute(Connection database, String... statements) throws SQLException {
        try (var statement = database.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }

    @Entity(name = "ReadOnlyUnitCountry")
    @NamedQuery(name = "ReadOnlyUnitCountry.all", query = "select c from ReadOnlyUnitCountry c",
            hints = @QueryHint(name = QueryHints.READ_ONLY, value = HintValues.TRUE))
    @Table(name = "RO_CU_COUNTRY")
    @ReadOnly
    public static class Country {
        @Id
        public int id;
        public String name;
    }

    @Entity(name = "ReadOnlyUnitCity")
    @NamedQuery(name = "ReadOnlyUnitCity.all", query = "select c from ReadOnlyUnitCity c",
            hints = @QueryHint(name = QueryHints.READ_ONLY, value = HintValues.TRUE))
    @Table(name = "RO_CU_CITY")
    public static class City {
        @Id
        public int id;
        public String name;
    }
}
