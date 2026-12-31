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
import java.util.function.Consumer;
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
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaQuery;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.queries.Cursor;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPool;
import org.eclipse.persistence.sessions.server.ServerSession;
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
 * databases with a connection pool of one connection each. Unless noted, each case runs with an entity manager created without properties and with composite unit
 * properties.
 */
public class TestReadOnlySessionCompositeUnit {
    private static final String MEMBER_PROPERTY = "test.member.property";

    private final String countries = "read-only-countries-" + UUID.randomUUID();
    private final String cities = "read-only-cities-" + UUID.randomUUID();
    private final String otherCities = "read-only-other-cities-" + UUID.randomUUID();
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

        SEPersistenceUnitInfo info = compositeUnit(jar.toUri().toURL());
        emf = Persistence.createEntityManagerFactory(info.getPersistenceUnitName(), unitProperties(info));
    }

    private Map<String, Object> unitProperties(SEPersistenceUnitInfo info) {
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info);
        properties.put(PersistenceUnitProperties.COMPOSITE_UNIT, "true");
        properties.put(PersistenceUnitProperties.WEAVING, "false");
        properties.put(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        properties.put(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES,
                Map.of(countries, databaseProperties(countries), cities, databaseProperties(cities)));
        return properties;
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
    public void validationOnlyInDefaultsOfCompositeUnit() throws Exception {
        emf.close();
        Properties defaults = new Properties();
        defaults.setProperty(PersistenceUnitProperties.VALIDATION_ONLY_PROPERTY, "false");
        Properties properties = new Properties(defaults);
        SEPersistenceUnitInfo info = compositeUnit(jar.toUri().toURL());
        properties.putAll(unitProperties(info));
        emf = Persistence.createEntityManagerFactory(info.getPersistenceUnitName(), properties);
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("city", cityName(em));
        }
    }

    @Test
    public void memberPropertiesWithDefaults() {
        Properties defaults = new Properties();
        defaults.setProperty(MEMBER_PROPERTY, "default");
        Map<String, Object> properties = Map.of(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES,
                Map.of(cities, new Properties(defaults)));
        try (EntityManager em = emf.createEntityManager(properties)) {
            assertEquals("default", readOnlySession(em).getSessionForName(cities).getProperty(MEMBER_PROPERTY));
        }
        try (EntityManager em = emf.createEntityManager(properties)) {
            SessionBroker session = (SessionBroker) em.unwrap(JpaEntityManager.class).getUnitOfWork().getParent();
            assertEquals("default", session.getSessionForName(cities).getProperty(MEMBER_PROPERTY));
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
        try (Connection otherDatabase = createOtherCityDatabase(); EntityManager em = emf.createEntityManager(otherCityProperties())) {
            SessionBroker session = readOnlySession(em);
            assertTrue(((ClientSession) session.getSessionForName(cities)).getConnectionPolicy().isExclusiveAlways());
            assertFalse(((ClientSession) session.getSessionForName(countries)).getConnectionPolicy().isExclusiveAlways());
            assertReadOnlyQueries(em, "other city");
        }
    }

    /** The members are RESOURCE_LOCAL persistence units, which ignore a JTA data source. */
    @Test
    public void jtaDataSourceOfMemberIsIgnored() {
        Map<String, Object> properties = Map.of(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES,
                Map.of(cities, Map.of(EntityManagerProperties.JTA_DATASOURCE, "jdbc/unknown",
                        EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always)));
        try (EntityManager em = emf.createEntityManager(properties)) {
            assertReadOnlyQueries(em, "city");
            assertEquals("city", cityName(em));
        }
    }

    /** With a pool of one connection, the persistence context needs the exclusive connection of the read-only session. */
    @Test(timeout = 10000)
    public void persistenceContextAfterReadOnlyQueryWithExclusiveConnection() {
        try (EntityManager em = emf.createEntityManager(exclusiveCityProperties())) {
            assertReadOnlyQueries(em, "city");
            assertEquals("city", cityName(em));
            em.clear();
            assertReadOnlyQueries(em, "city");
            em.getTransaction().begin();
            em.find(City.class, 2).rename("changed");
            em.getTransaction().commit();
            assertEquals("changed", cityName(em));
        }
    }

    /** An open cursor keeps its connection when a persistence context is created. */
    @Test(timeout = 10000)
    public void persistenceContextWhileReadOnlyCursorIsOpen() throws Exception {
        try (Connection otherDatabase = createOtherCityDatabase()) {
            execute(otherDatabase, "insert into RO_CU_CITY values (4, 'fourth city')", "insert into RO_CU_CITY values (5, 'fifth city')");
            try (EntityManager em = emf.createEntityManager(otherCityProperties())) {
                Cursor cursor = readOnlyCityCursor(em);
                assertEquals("other city", ((City) cursor.next()).name);
                assertNoPersistenceContext(em);
                assertFalse(cursor.isClosed());
                assertEquals("other city", cityName(em));
                assertFalse(cursor.isClosed());
                assertEquals("fourth city", ((City) cursor.next()).name);
                cursor.close();
            }
        }
    }

    /** An open cursor keeps its connection, new queries use the database that the properties now ask for. */
    @Test(timeout = 10000)
    public void removedConnectionPropertiesOfMemberWhileReadOnlyCursorIsOpen() throws Exception {
        try (Connection otherDatabase = createOtherCityDatabase()) {
            execute(otherDatabase, "insert into RO_CU_CITY values (4, 'fourth city')", "insert into RO_CU_CITY values (5, 'fifth city')");
            try (EntityManager em = emf.createEntityManager(otherCityProperties())) {
                Cursor cursor = readOnlyCityCursor(em);
                assertEquals("other city", ((City) cursor.next()).name);
                assertFalse(cursor.isClosed());
                em.setProperty(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES, Map.of());
                assertReadOnlyQueries(em, "city");
                assertFalse(cursor.isClosed());
                assertEquals("fourth city", ((City) cursor.next()).name);
                cursor.close();
            }
        }
    }

    /** The replaced read-only session returns its connection when its last cursor is closed. */
    @Test(timeout = 10000)
    public void replacedReadOnlySessionReturnsConnectionAfterLastCursor() throws Exception {
        execute(cityDatabase, "insert into RO_CU_CITY values (4, 'fourth city')", "insert into RO_CU_CITY values (5, 'fifth city')");
        try (EntityManager em = emf.createEntityManager(exclusiveCityProperties())) {
            Cursor first = readOnlyCityCursor(em);
            Cursor second = readOnlyCityCursor(em);
            em.setProperty(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES, Map.of());
            assertFalse(first.isClosed());
            first.close();
            assertFalse(second.isClosed());
            assertEquals(1, usedCityConnections());
            // Reading all rows closes the cursor.
            while (second.hasNext()) {
                second.next();
            }
            assertTrue(second.isClosed());
            assertEquals(0, usedCityConnections());
            assertEquals("city", cityName(em));
        }
    }

    /** The persistence context has its own connection, the one of the read-only session is not needed after the cursor. */
    @Test(timeout = 10000)
    public void readOnlySessionReturnsConnectionAfterCursorWithPersistenceContext() throws Exception {
        execute(cityDatabase, "insert into RO_CU_CITY values (4, 'fourth city')", "insert into RO_CU_CITY values (5, 'fifth city')");
        cityPool().setMaxNumberOfConnections(2);
        try (EntityManager em = emf.createEntityManager(exclusiveCityProperties())) {
            Cursor cursor = readOnlyCityCursor(em);
            assertEquals("city", cityName(em));
            assertFalse(cursor.isClosed());
            assertEquals(2, usedCityConnections());
            cursor.close();
            assertEquals(1, usedCityConnections());
            try (EntityManager other = emf.createEntityManager(exclusiveCityProperties())) {
                assertEquals("city", cityName(other));
            }
        }
        assertEquals(0, usedCityConnections());
    }

    private Map<String, Object> exclusiveCityProperties() {
        return Map.of(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES,
                Map.of(cities, Map.of(EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always)));
    }

    private ConnectionPool cityPool() {
        SessionBroker broker = (SessionBroker) emf.unwrap(AbstractSession.class);
        return ((ServerSession) broker.getSessionForName(cities)).getDefaultConnectionPool();
    }

    private int usedCityConnections() {
        ConnectionPool pool = cityPool();
        return pool.getTotalNumberOfConnections() - pool.getConnectionsAvailable().size();
    }

    private static Cursor readOnlyCityCursor(EntityManager em) {
        ReadAllQuery query = new ReadAllQuery(City.class);
        query.addAscendingOrdering("id");
        query.setIsReadOnly(true);
        // With a page size of one the cursor stays open after the first rows.
        query.useCursoredStream(1, 1);
        return ((JpaQuery<?>) em.unwrap(JpaEntityManager.class).createQuery(query)).getResultCursor();
    }

    @Test(timeout = 10000)
    public void removedConnectionPropertiesOfMember() throws Exception {
        assertDefaultDatabaseAfter(em -> em.setProperty(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES, Map.of()));
    }

    @Test(timeout = 10000)
    public void replacedPropertiesWithoutConnectionPropertiesOfMember() throws Exception {
        assertDefaultDatabaseAfter(em -> em.unwrap(EntityManagerImpl.class).setProperties(Map.of()));
    }

    /** Both the read-only session and a persistence context use the database of the member again. */
    private void assertDefaultDatabaseAfter(Consumer<EntityManager> removal) throws Exception {
        try (Connection otherDatabase = createOtherCityDatabase()) {
            try (EntityManager em = emf.createEntityManager(otherCityProperties())) {
                assertReadOnlyQueries(em, "other city");
                removal.accept(em);
                assertReadOnlyQueries(em, "city");
            }
            try (EntityManager em = emf.createEntityManager(otherCityProperties())) {
                assertReadOnlyQueries(em, "other city");
                removal.accept(em);
                assertEquals("city", cityName(em));
            }
        }
    }

    /** Reads a value, so that the shared cache is not used, through a persistence context. */
    private static String cityName(EntityManager em) {
        String name = em.createQuery("select c.name from ReadOnlyUnitCity c order by c.id", String.class).setMaxResults(1).getSingleResult();
        assertTrue(em.unwrap(EntityManagerImpl.class).hasActivePersistenceContext());
        return name;
    }

    private Connection createOtherCityDatabase() throws SQLException {
        Connection database = DriverManager.getConnection(url(otherCities), "sa", "");
        execute(database, "create table RO_CU_CITY (ID integer primary key, NAME varchar(255))",
                "insert into RO_CU_CITY values (3, 'other city')");
        return database;
    }

    private Map<String, Object> otherCityProperties() {
        return Map.of(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES,
                Map.of(cities, Map.of(PersistenceUnitProperties.JDBC_URL, url(otherCities),
                        EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always)));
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
                PersistenceUnitProperties.JDBC_PASSWORD, "",
                PersistenceUnitProperties.CONNECTION_POOL + PersistenceUnitProperties.CONNECTION_POOL_INITIAL, "1",
                PersistenceUnitProperties.CONNECTION_POOL + PersistenceUnitProperties.CONNECTION_POOL_MIN, "1",
                PersistenceUnitProperties.CONNECTION_POOL + PersistenceUnitProperties.CONNECTION_POOL_MAX, "1");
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

        /** Change tracking only sees changes that are made in the entity itself. */
        void rename(String newName) {
            name = newName;
        }
    }
}
