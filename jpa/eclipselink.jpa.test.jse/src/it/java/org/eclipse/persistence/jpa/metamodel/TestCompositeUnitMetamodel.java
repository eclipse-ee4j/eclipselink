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
package org.eclipse.persistence.jpa.metamodel;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.ManagedType;
import jakarta.persistence.metamodel.Metamodel;
import jakarta.persistence.metamodel.Type.PersistenceType;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metamodel.ManagedTypeImpl;
import org.eclipse.persistence.internal.jpa.metamodel.MetamodelImpl;
import org.eclipse.persistence.internal.jpa.metamodel.proxy.AttributeProxyImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.jpa.metamodel.model.CompositeModels.Area;
import org.eclipse.persistence.jpa.metamodel.model.CompositeModels.City;
import org.eclipse.persistence.jpa.metamodel.model.CompositeModels.Country;
import org.eclipse.persistence.jpa.metamodel.model.CompositeModels.Named;
import org.eclipse.persistence.jpa.metamodel.model.CompositeModels_.Area_;
import org.eclipse.persistence.jpa.metamodel.model.CompositeModels_.City_;
import org.eclipse.persistence.jpa.metamodel.model.CompositeModels_.Country_;
import org.eclipse.persistence.jpa.metamodel.model.CompositeModels_.Named_;
import org.eclipse.persistence.jpa.metamodel.model.CompositeModels_.NamedFields;
import org.eclipse.persistence.jpa.metamodel.model.CompositeModels_.StreetFields;
import org.eclipse.persistence.jpa.metamodel.model.CompositeRiver;
import org.eclipse.persistence.jpa.metamodel.model.CompositeRiverInfo;
import org.eclipse.persistence.jpa.metamodel.model.CompositeRiverMeta;
import org.eclipse.persistence.jpa.metamodel.model.CompositeRiver_;
import org.eclipse.persistence.jpa.metamodel.model.CompositeStreet;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** The metamodel of a composite persistence unit and the canonical metamodel classes of its members. */
public class TestCompositeUnitMetamodel {

    /** The order of the members changes from factory to factory, so the tests for classes in two members create several. */
    private static final int FACTORIES = 16;

    private static final String SUFFIX = "<property name=\"eclipselink.canonicalmodel.suffix\" value=\"Meta\"/>";

    private static final SessionCustomizer RIVER_CUSTOMIZER = session -> ((AbstractSession) session)
            .addStaticMetamodelClass(CompositeRiver.class.getName(), CompositeRiverMeta.class.getName());

    /** The metamodel classes by their managed classes. */
    private static final Map<Class<?>, Class<?>> CLASSES = Map.of(
            Named.class, Named_.class,
            Country.class, Country_.class,
            Area.class, Area_.class,
            City.class, City_.class,
            CompositeStreet.class, StreetFields.class,
            CompositeRiver.class, CompositeRiverMeta.class);

    private final String first = "metamodel-first-" + UUID.randomUUID();
    private final String second = "metamodel-second-" + UUID.randomUUID();
    private final String third = "metamodel-third-" + UUID.randomUUID();
    private final Map<String, Object> compositeProperties = new HashMap<>();
    private final List<Path> jars = new ArrayList<>();
    private EntityManagerFactory emf;

    @Before
    public void createUnit() throws Exception {
        emf = createFactory(Map.of(),
                member(first, "", Named.class, Country.class, Area.class),
                member(second, "", Named.class, City.class, CompositeStreet.class, StreetFields.class),
                member(third, SUFFIX, CompositeRiver.class));
    }

    /** Create a factory of a new composite persistence unit with these members. */
    private EntityManagerFactory createFactory(Map<String, String> orm, Member... members) throws Exception {
        // The fields keep the values of the last factory.
        for (Class<?> metamodelClass : Stream.concat(CLASSES.values().stream(), Stream.of(NamedFields.class, CompositeRiver_.class)).toList()) {
            for (Field field : metamodelClass.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) && !field.isSynthetic()) {
                    field.set(null, null);
                }
            }
        }

        Path jar = Files.createTempFile("metamodel-members-", ".jar");
        jars.add(jar);
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("META-INF/persistence.xml"));
            output.write(("""
                    <persistence xmlns="https://jakarta.ee/xml/ns/persistence"
                                 xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                                 xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence https://jakarta.ee/xml/ns/persistence/persistence_4_0.xsd"
                                 version="4.0">
                    """ + Stream.of(members).map(Member::xml).collect(Collectors.joining()) + "</persistence>").getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            for (Map.Entry<String, String> file : orm.entrySet()) {
                output.putNextEntry(new JarEntry(file.getKey()));
                output.write(file.getValue().getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }

        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName("metamodel-composite-" + UUID.randomUUID());
        info.setPersistenceProviderClassName(PersistenceProvider.class.getName());
        info.setPersistenceXMLSchemaVersion("4.0");
        info.setTransactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        info.setClassLoader(getClass().getClassLoader());
        info.setNewTempClassLoader(getClass().getClassLoader());
        info.setPersistenceUnitRootUrl(getClass().getProtectionDomain().getCodeSource().getLocation());
        info.setExcludeUnlistedClasses(true);
        info.setJarFileUrls(List.of(jar.toUri().toURL()));
        info.setProperties(new Properties());
        info.getProperties().put(PersistenceUnitProperties.COMPOSITE_UNIT, "true");

        Map<String, Object> properties = new HashMap<>(compositeProperties);
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info);
        properties.put(PersistenceUnitProperties.WEAVING, "false");
        properties.put(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES,
                Stream.of(members).collect(Collectors.toMap(Member::name, member -> databaseProperties(member.name()))));
        return Persistence.createEntityManagerFactory(info.getPersistenceUnitName(), properties);
    }

    @After
    public void closeUnit() throws Exception {
        try {
            if (emf != null) {
                emf.close();
            }
        } finally {
            for (Path jar : jars) {
                Files.deleteIfExists(jar);
            }
        }
    }

    @Test
    public void typesOfAllMembers() {
        Metamodel metamodel = emf.getMetamodel();
        assertEquals(CLASSES.keySet(), javaTypes(metamodel.getManagedTypes()));
        assertEquals(CLASSES.size(), metamodel.getManagedTypes().size());
        assertEquals(Set.of(Country.class, City.class, CompositeStreet.class, CompositeRiver.class), javaTypes(metamodel.getEntities()));
        assertEquals(Set.of(Area.class), javaTypes(metamodel.getEmbeddables()));
        assertEquals(Set.of(Named.class), javaTypes(((MetamodelImpl) metamodel).getMappedSuperclasses()));
        assertSame(metamodel.entity(City.class), metamodel.entity("CompositeCity"));
    }

    @Test
    public void fieldsAreSet() throws Exception {
        Metamodel metamodel = emf.getMetamodel();
        for (Map.Entry<Class<?>, Class<?>> entry : CLASSES.entrySet()) {
            ManagedType<?> type = metamodel.managedType(entry.getKey());
            assertSame(type, entry.getValue().getDeclaredField("class_").get(null));
            List<Field> fields = attributeFields(entry.getValue());
            assertEquals(type.getDeclaredAttributes().size(), fields.size());
            for (Field field : fields) {
                assertSame(type.getDeclaredAttribute(field.getName()), field.get(null));
            }
        }
    }

    /** As in other persistence units, the fields have proxies until the unit is deployed. */
    @Test
    public void proxiesBeforeDeployment() throws Exception {
        for (Class<?> metamodelClass : List.of(Named_.class, Country_.class, Area_.class, City_.class, StreetFields.class, CompositeRiverMeta.class)) {
            for (Field field : attributeFields(metamodelClass)) {
                assertTrue(field.toString(), field.get(null) instanceof AttributeProxyImpl);
            }
        }

        assertNull(CompositeRiver_.length);

        Attribute<City, Integer> proxy = City_.inhabitants;
        assertEquals("inhabitants", proxy.getName());
        assertSame(emf.getMetamodel().entity(City.class).getAttribute("inhabitants"), City_.inhabitants);
    }

    @Test
    public void sharedMappedSuperclass() {
        Metamodel metamodel = emf.getMetamodel();
        ManagedType<Named> named = metamodel.managedType(Named.class);
        assertSame(named, metamodel.entity(Country.class).getSupertype());
        assertSame(named, metamodel.entity(City.class).getSupertype());
        assertNull(metamodel.entity(CompositeStreet.class).getSupertype());
    }

    @Test
    public void attributeTypeOfAnotherMember() {
        Metamodel metamodel = emf.getMetamodel();
        assertSame(metamodel.entity(City.class), metamodel.entity(Country.class).getSingularAttribute("capital").getType());
        assertSame(metamodel.embeddable(Area.class), metamodel.entity(Country.class).getSingularAttribute("area").getType());
    }

    @Test
    public void idClass() {
        Metamodel metamodel = emf.getMetamodel();
        EntityType<CompositeStreet> street = metamodel.entity(CompositeStreet.class);
        assertFalse(street.hasSingleIdAttribute());
        assertEquals(Set.of("city", "number"),
                street.getIdClassAttributes().stream().map(Attribute::getName).collect(Collectors.toSet()));
        assertTrue(metamodel.entity(City.class).hasSingleIdAttribute());
    }

    @Test
    public void criteriaQueriesWithStaticMetamodel() throws Exception {
        execute(first, "create table CM_COUNTRY (ID integer primary key, NAME varchar(255), LAND integer, WATER integer, CAPITAL_ID integer)");
        execute(first, "create table Country_LANGUAGES (Country_ID integer, LANGUAGES varchar(255))");
        execute(second, "create table CM_CITY (ID integer primary key, NAME varchar(255), INHABITANTS integer)");
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            City city = new City();
            city.id = 1;
            city.name = "Prague";
            city.inhabitants = 1300000;
            em.persist(city);
            Country country = new Country();
            country.id = 2;
            country.name = "Czechia";
            country.area = new Area();
            country.area.land = 77;
            country.capital = city;
            em.persist(country);
            em.getTransaction().commit();
            em.clear();

            CriteriaBuilder builder = emf.getCriteriaBuilder();
            CriteriaQuery<City> cities = builder.createQuery(City.class);
            Root<City> cityRoot = cities.from(City.class);
            cities.select(cityRoot).where(builder.gt(cityRoot.get(City_.inhabitants), 1000), builder.equal(cityRoot.get(City_.name), "Prague"));
            assertEquals(1, em.createQuery(cities).getSingleResult().id);

            CriteriaQuery<String> countries = builder.createQuery(String.class);
            Root<Country> countryRoot = countries.from(Country.class);
            countries.select(countryRoot.get(Country_.name)).where(builder.equal(countryRoot.get(Country_.area).get(Area_.land), 77));
            assertEquals("Czechia", em.createQuery(countries).getSingleResult());
        }
    }

    /** The public constructor for an entity manager. */
    @Test
    public void metamodelOfAnEntityManager() {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(CLASSES.keySet().stream().map(Class::getName).collect(Collectors.toSet()),
                    new MetamodelImpl(em).getManagedTypesMap().keySet());
        }
    }

    /** The second member has the mapped superclass, but no entity that extends it. */
    @Test
    public void mappedSuperclassWithoutSubclassInOneMember() throws Exception {
        for (int i = 0; i < FACTORIES; i++) {
            try (EntityManagerFactory factory = createFactory(Map.of(),
                    member("a", "", Named.class, City.class), member("b", "", Named.class, CompositeStreet.class))) {
                ManagedType<Named> named = factory.getMetamodel().managedType(Named.class);
                assertEquals(Set.of("id", "name"), named.getAttributes().stream().map(Attribute::getName).collect(Collectors.toSet()));
                assertSame(named.getAttribute("name"), Named_.name);
            }
        }
    }

    /** The metamodel class has no default name, and only one member lists it: with or without the mapped superclass. */
    @Test
    public void listedMetamodelClassOfSharedSuperclass() throws Exception {
        for (int i = 0; i < FACTORIES; i++) {
            try (EntityManagerFactory factory = createFactory(Map.of(),
                    member("a", "", Named.class, City.class, NamedFields.class), member("b", "", Named.class, CompositeRiver.class))) {
                assertTrue(NamedFields.name instanceof AttributeProxyImpl);
                assertSame(factory.getMetamodel().managedType(Named.class).getAttribute("name"), NamedFields.name);
                assertSame(NamedFields.name, Named_.name);
            }
            try (EntityManagerFactory factory = createFactory(Map.of(),
                    member("a", "", Named.class, City.class), member("b", "", CompositeRiver.class, NamedFields.class))) {
                assertTrue(NamedFields.name instanceof AttributeProxyImpl);
                assertSame(factory.getMetamodel().managedType(Named.class).getAttribute("name"), NamedFields.name);
                assertSame(NamedFields.name, Named_.name);
            }
        }
    }

    /** Each member has its own suffix for the metamodel classes, and both classes exist. */
    @Test
    public void sharedClassWithTwoSuffixes() throws Exception {
        for (int i = 0; i < FACTORIES; i++) {
            try (EntityManagerFactory factory = createFactory(Map.of(),
                    member("a", SUFFIX, CompositeRiver.class), member("b", "", CompositeRiver.class))) {
                assertTrue(CompositeRiverMeta.length instanceof AttributeProxyImpl);
                assertTrue(CompositeRiver_.length instanceof AttributeProxyImpl);
                Attribute<?, ?> length = factory.getMetamodel().entity(CompositeRiver.class).getAttribute("length");
                assertSame(length, CompositeRiverMeta.length);
                assertSame(length, CompositeRiver_.length);
            }
        }
    }

    /** The suffix of a member does not apply to the entities of others, where the name can belong to an unrelated class. */
    @Test
    public void suffixOfAnotherMember() throws Exception {
        String suffix = SUFFIX.replace("Meta", "Info");
        for (int i = 0; i < FACTORIES; i++) {
            CompositeRiverInfo.length = "unrelated";
            try (EntityManagerFactory factory = createFactory(Map.of(),
                    member("a", "", CompositeRiver.class, Named.class, City.class), member("b", suffix, CompositeStreet.class, StreetFields.class))) {
                Metamodel metamodel = factory.getMetamodel();
                assertSame(metamodel.entity(CompositeRiver.class).getAttribute("length"), CompositeRiver_.length);
                assertSame(metamodel.entity(City.class).getAttribute("inhabitants"), City_.inhabitants);
                assertSame(metamodel.managedType(Named.class).getAttribute("name"), Named_.name);
                assertSame(metamodel.entity(CompositeStreet.class).getAttribute("number"), StreetFields.number);
                assertEquals("unrelated", CompositeRiverInfo.length);
            }
        }
    }

    /** The composite sets the suffix, the member does not. */
    @Test
    public void suffixOfTheComposite() throws Exception {
        compositeProperties.put(PersistenceUnitProperties.CANONICAL_MODEL_SUFFIX, "Meta");
        try (EntityManagerFactory factory = createFactory(Map.of(), member("a", "", CompositeRiver.class))) {
            assertRiverMeta(factory);
        }
    }

    /** The types of an entity in two members have the descriptor that the session broker uses. */
    @Test
    public void descriptorOfSharedEntity() throws Exception {
        for (int i = 0; i < FACTORIES; i++) {
            try (EntityManagerFactory factory = createFactory(Map.of(),
                    member("a", "", CompositeRiver.class), member("b", "", CompositeRiver.class))) {
                Object descriptor = JpaHelper.getDatabaseSession(factory).getDescriptor(CompositeRiver.class);
                assertSame(descriptor, ((ManagedTypeImpl<?>) factory.getMetamodel().entity(CompositeRiver.class)).getDescriptor());
                assertSame(descriptor, new MetamodelImpl(factory).getManagedTypesMap().get(CompositeRiver.class.getName()).getDescriptor());
            }
        }
    }

    /** An entity in one member that is a mapped superclass in another one is always an entity. */
    @Test
    public void entityAndMappedSuperclass() throws Exception {
        String orm = """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="3.0">
                    <mapped-superclass class="%s" metadata-complete="true">
                        <attributes><id name="id"/><basic name="length"/></attributes>
                    </mapped-superclass>
                </entity-mappings>
                """.formatted(CompositeRiver.class.getName());
        for (int i = 0; i < FACTORIES; i++) {
            try (EntityManagerFactory factory = createFactory(Map.of("META-INF/river.xml", orm),
                    member("a", "", CompositeRiver.class),
                    new Member("b", "<mapping-file>META-INF/river.xml</mapping-file>", "", CompositeStreet.class))) {
                Metamodel metamodel = factory.getMetamodel();
                assertEquals(PersistenceType.ENTITY, metamodel.managedType(CompositeRiver.class).getPersistenceType());
                assertEquals(Set.of(CompositeRiver.class, CompositeStreet.class), javaTypes(metamodel.getEntities()));
                assertEquals(Set.of(), ((MetamodelImpl) metamodel).getMappedSuperclasses());
            }
        }
    }

    /** A session broker that is configured in sessions.xml, not by a composite persistence unit. */
    @Test
    public void sessionBrokerFromSessionsXml() throws Exception {
        Path sessions = Files.createTempFile("metamodel-sessions-", ".xml");
        jars.add(sessions);
        Files.writeString(sessions, """
                <?xml version="1.0"?>
                <sessions version="3" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
                    <session xsi:type="server-session">
                        <name>rivers</name>
                        <primary-project xsi:type="class">%s</primary-project>
                        <login xsi:type="database-login">
                            <platform-class>org.eclipse.persistence.platform.database.H2Platform</platform-class>
                            <user-name>sa</user-name><password></password>
                            <driver-class>org.h2.Driver</driver-class><connection-url>%s</connection-url>
                        </login>
                    </session>
                    <session xsi:type="session-broker"><name>broker</name><session-name>rivers</session-name></session>
                </sessions>
                """.formatted(RiverProject.class.getName(), url(first)));
        CompositeRiver_.length = null;
        try (EntityManagerFactory factory = brokerConfiguration(sessions).createEntityManagerFactory()) {
            assertTrue(JpaHelper.getDatabaseSession(factory).isSessionBroker());
            assertSame(factory.getMetamodel().entity(CompositeRiver.class).getAttribute("length"), CompositeRiver_.length);
        }

        // The names of the metamodel classes come from the broker, because the session has none
        CompositeRiver_.length = null;
        CompositeRiverMeta.length = null;
        try (EntityManagerFactory factory = brokerConfiguration(sessions)
                .property(PersistenceUnitProperties.CANONICAL_MODEL_SUFFIX, "Meta").createEntityManagerFactory()) {
            assertTrue(CompositeRiverMeta.length instanceof AttributeProxyImpl);
            assertSame(factory.getMetamodel().entity(CompositeRiver.class).getAttribute("length"), CompositeRiverMeta.length);
            assertNull(CompositeRiver_.length);
        }

        CompositeRiverMeta.length = null;
        try (EntityManagerFactory factory = brokerConfiguration(sessions)
                .property(PersistenceUnitProperties.SESSION_CUSTOMIZER, RIVER_CUSTOMIZER).createEntityManagerFactory()) {
            assertSame(factory.getMetamodel().entity(CompositeRiver.class).getAttribute("length"), CompositeRiverMeta.length);
        }
    }

    private static PersistenceConfiguration brokerConfiguration(Path sessions) {
        return new PersistenceConfiguration("metamodel-sessions-" + UUID.randomUUID())
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .property(PersistenceUnitProperties.SESSIONS_XML, sessions.toString())
                .property(PersistenceUnitProperties.SESSION_NAME, "broker");
    }

    /** A customizer adds a metamodel class to the session broker of the composite, not to the member. */
    @Test
    public void metamodelClassOfTheSessionBroker() throws Exception {
        compositeProperties.put(PersistenceUnitProperties.SESSION_CUSTOMIZER, RIVER_CUSTOMIZER);
        try (EntityManagerFactory factory = createFactory(Map.of(),
                member("a", "", CompositeRiver.class), member("b", "", Named.class, City.class))) {
            Metamodel metamodel = factory.getMetamodel();
            assertSame(metamodel.entity(CompositeRiver.class).getAttribute("length"), CompositeRiverMeta.length);
            assertSame(metamodel.entity(City.class).getAttribute("inhabitants"), City_.inhabitants);
        }
    }

    /** A factory that is closed before its deployment does not prevent the use of the metamodel classes with another one. */
    @Test
    public void closedFactoryBeforeDeployment() throws Exception {
        for (int i = 0; i < FACTORIES; i++) {
            EntityManagerFactory composite = createFactory(Map.of(), member("a", "", CompositeStreet.class, StreetFields.class));
            composite.close();
            EntityManagerFactory standalone = streets().createEntityManagerFactory();
            standalone.close();
            try (EntityManagerFactory factory = streets().createEntityManagerFactory()) {
                assertTrue(StreetFields.city instanceof AttributeProxyImpl);
                assertEquals("city", StreetFields.city.getName());
                assertSame(factory.getMetamodel().entity(CompositeStreet.class).getAttribute("city"), StreetFields.city);
            }
            // The proxies only have weak references
            assertFalse(composite.isOpen());
            assertFalse(standalone.isOpen());
        }
    }

    /** Without an open factory, the exception says that the closed one can't be deployed, also when asked again. */
    @Test
    public void onlyClosedFactory() {
        StreetFields.city = null;
        EntityManagerFactory closed = streets().createEntityManagerFactory();
        closed.close();
        for (int i = 0; i < 2; i++) {
            PersistenceException exception = assertThrows(PersistenceException.class, () -> StreetFields.city.getName());
            assertTrue(exception.getMessage(), exception.getMessage().contains("EclipseLink-28013"));
        }
        // The proxies only have weak references
        assertFalse(closed.isOpen());
    }

    private static PersistenceConfiguration streets() {
        return unit().managedClass(CompositeStreet.class).managedClass(StreetFields.class);
    }

    /** A persistence unit that is not composite. */
    private static PersistenceConfiguration unit() {
        PersistenceConfiguration configuration = new PersistenceConfiguration("metamodel-unit-" + UUID.randomUUID())
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .property(PersistenceUnitProperties.WEAVING, "false");
        databaseProperties("unit").forEach(configuration::property);
        return configuration;
    }

    /** The proxies use the suffix in a persistence unit that is not composite, too. */
    @Test
    public void suffixOfOtherUnit() {
        CompositeRiver_.length = null;
        CompositeRiverMeta.length = null;
        try (EntityManagerFactory factory = unit().managedClass(CompositeRiver.class)
                .property(PersistenceUnitProperties.CANONICAL_MODEL_SUFFIX, "Meta").createEntityManagerFactory()) {
            assertRiverMeta(factory);
        }
    }

    private static void assertRiverMeta(EntityManagerFactory factory) {
        assertTrue(CompositeRiverMeta.length instanceof AttributeProxyImpl);
        assertEquals("length", CompositeRiverMeta.length.getName());
        assertSame(factory.getMetamodel().entity(CompositeRiver.class).getAttribute("length"), CompositeRiverMeta.length);
        assertNull(CompositeRiver_.length);
    }

    /** The metamodel class is for a mapped superclass, but another member maps the class as an entity. */
    @Test
    public void fieldForAnotherKindOfType() throws Exception {
        String orm = """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="3.0">
                    <entity class="%s" metadata-complete="true">
                        <attributes><id name="id"/><basic name="name"/></attributes>
                    </entity>
                </entity-mappings>
                """.formatted(Named.class.getName());
        for (int i = 0; i < FACTORIES; i++) {
            try (EntityManagerFactory factory = createFactory(Map.of("META-INF/named.xml", orm),
                    member("a", "", Named.class, City.class, CompositeRiver.class),
                    new Member("b", "<mapping-file>META-INF/named.xml</mapping-file>", "", CompositeStreet.class, StreetFields.class))) {
                Metamodel metamodel = factory.getMetamodel();
                assertSame(metamodel.entity(Named.class).getAttribute("name"), Named_.name);
                assertNull(Named_.class_);
                assertSame(metamodel.entity(City.class), City_.class_);
                assertSame(metamodel.entity(City.class).getAttribute("inhabitants"), City_.inhabitants);
                assertSame(metamodel.entity(CompositeRiver.class).getAttribute("length"), CompositeRiver_.length);
                assertSame(metamodel.entity(CompositeStreet.class), StreetFields.class_);
            }
        }
    }

    public static class RiverProject extends Project {
        public RiverProject() {
            RelationalDescriptor descriptor = new RelationalDescriptor();
            descriptor.setJavaClass(CompositeRiver.class);
            descriptor.setTableName("CM_RIVER");
            descriptor.addPrimaryKeyFieldName("ID");
            descriptor.setAlias("CompositeRiver");
            descriptor.addDirectMapping("id", "ID");
            descriptor.addDirectMapping("length", "LENGTH");
            addDescriptor(descriptor);
        }
    }

    private static Set<Class<?>> javaTypes(Set<? extends ManagedType<?>> types) {
        return types.stream().map(ManagedType::getJavaType).collect(Collectors.toSet());
    }

    private static List<Field> attributeFields(Class<?> metamodelClass) {
        return Stream.of(metamodelClass.getDeclaredFields())
                .filter(field -> Attribute.class.isAssignableFrom(field.getType())).toList();
    }

    private static String url(String member) {
        return "jdbc:h2:mem:" + member + ";DB_CLOSE_DELAY=-1";
    }

    private static void execute(String member, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url(member), "sa", ""); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static Map<String, Object> databaseProperties(String member) {
        return Map.of(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver",
                PersistenceUnitProperties.JDBC_URL, url(member),
                PersistenceUnitProperties.JDBC_USER, "sa",
                PersistenceUnitProperties.JDBC_PASSWORD, "");
    }

    private static Member member(String name, String property, Class<?>... classes) {
        return new Member(name, "", property, classes);
    }

    private record Member(String name, String mappingFile, String property, Class<?>... classes) {
        String xml() {
            return """
                    <persistence-unit name="%s" transaction-type="RESOURCE_LOCAL">
                        <provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>
                        %s%s
                        <exclude-unlisted-classes>true</exclude-unlisted-classes>
                        <validation-mode>NONE</validation-mode>
                        <properties><property name="eclipselink.composite-unit.member" value="true"/>%s</properties>
                    </persistence-unit>
                    """.formatted(name, mappingFile, Stream.of(classes).map(type -> "<class>" + type.getName() + "</class>").collect(Collectors.joining()), property);
        }
    }
}
