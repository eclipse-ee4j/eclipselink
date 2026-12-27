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
package org.eclipse.persistence.jpa.namedgraphs;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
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

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryDelegate;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.jpa.namedgraphs.model.CompositeGraphModels.Book;
import org.eclipse.persistence.jpa.namedgraphs.model.CompositeGraphModels.Novel;
import org.eclipse.persistence.jpa.namedgraphs.model.CompositeGraphModels.Publisher;
import org.eclipse.persistence.jpa.namedgraphs.model.CompositeGraphModels.Shop;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Named entity graphs of a composite persistence unit whose two members use different databases. */
public class TestCompositeUnitEntityGraphs {
    private static final String FETCH_GRAPH = "jakarta.persistence.fetchgraph";
    private static final String LOAD_GRAPH = "jakarta.persistence.loadgraph";

    private final String books = "graph-books-" + UUID.randomUUID();
    private final String publishers = "graph-publishers-" + UUID.randomUUID();
    private Path jar;
    private EntityManagerFactory emf;

    @Before
    public void createUnit() throws Exception {
        execute(books, "create table CNG_BOOK (ID integer primary key, DTYPE varchar(31), TITLE varchar(255), SUMMARY varchar(255), GENRE varchar(255), PUBLISHER_ID integer)",
                "insert into CNG_BOOK values (1, 'CompositeGraphBook', 'title', 'summary', null, 1)");
        execute(publishers, "create table CNG_PUBLISHER (ID integer primary key, NAME varchar(255), CITY varchar(255))",
                "create table CNG_SHOP (ID integer primary key)",
                "insert into CNG_PUBLISHER values (1, 'name', 'city')");
        emf = createFactory(member(books, Book.class, Novel.class), member(publishers, Publisher.class, Shop.class));
    }

    @After
    public void closeUnit() throws Exception {
        try {
            closeFactory();
        } finally {
            Files.deleteIfExists(jar);
            execute(books, "shutdown");
            execute(publishers, "shutdown");
        }
    }

    private void closeFactory() {
        if (emf != null) {
            emf.close();
            emf = null;
        }
    }

    @Test
    public void graphsByName() {
        try (EntityManager em = emf.createEntityManager()) {
            EntityGraph<?> graph = em.getEntityGraph("Book.publisher");
            assertEquals("Book.publisher", graph.getName());
            assertTrue(graph.hasAttributeNode("title"));
            assertTrue(graph.hasAttributeNode("publisher"));
            assertFalse(graph.hasAttributeNode("summary"));
            assertEquals("Publisher.name", em.getEntityGraph(Publisher.class, "Publisher.name").getName());
            assertEquals("Book.publisher", em.createEntityGraph("Book.publisher").getName());
            assertThrows(IllegalArgumentException.class, () -> em.getEntityGraph(Book.class, "Publisher.name"));
            assertThrows(IllegalArgumentException.class, () -> em.getEntityGraph("missing"));
            assertNull(em.createEntityGraph("missing"));
        }
    }

    @Test
    public void graphsByType() {
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals(Set.of("Book.publisher", "Book.distributed"), names(em.getEntityGraphs(Book.class)));
            assertEquals(Set.of("Book.publisher", "Book.distributed", "Novel.genre"), names(em.getEntityGraphs(Novel.class)));
            assertEquals(Set.of("Publisher.name"), names(em.getEntityGraphs(Publisher.class)));
            assertEquals(List.of(), em.getEntityGraphs(Shop.class));
        }
    }

    @Test
    public void graphsOfFactory() {
        // The factory delegate has its own implementation.
        for (EntityManagerFactory factory : List.of(emf, emf.unwrap(EntityManagerFactoryDelegate.class))) {
            assertEquals(Set.of("Book.publisher", "Book.distributed", "Novel.genre"), factory.getNamedEntityGraphs(Book.class).keySet());
            assertEquals(Set.of("Novel.genre"), factory.getNamedEntityGraphs(Novel.class).keySet());
            assertEquals(Set.of("Publisher.name"), factory.getNamedEntityGraphs(Publisher.class).keySet());
            assertEquals(Set.of("Book.publisher", "Book.distributed", "Novel.genre", "Publisher.name"),
                    factory.getNamedEntityGraphs(Object.class).keySet());
            assertEquals(Map.of(), factory.getNamedEntityGraphs(Shop.class));
        }
    }

    @Test
    public void namedGraphAsLoadGraph() {
        assertLoaded(em -> em.find(Book.class, 1, Map.of(LOAD_GRAPH, em.getEntityGraph("Book.publisher"))), true, true);
        assertLoaded(em -> em.find(Book.class, 1, Map.of(LOAD_GRAPH, "Book.publisher")), true, true);
        assertLoaded(em -> em.find(em.getEntityGraph(Book.class, "Book.publisher"), 1), true, true);
        assertLoaded(em -> query(em).setHint(LOAD_GRAPH, em.getEntityGraph("Book.publisher")).getSingleResult(), true, true);
        assertLoaded(em -> query(em).setHint(LOAD_GRAPH, "Book.publisher").getSingleResult(), true, true);
        assertLoaded(em -> em.createNamedQuery("Book.loadGraph", Book.class).getSingleResult(), true, true);
        assertLoaded(em -> query(em).getSingleResult(), true, false);
    }

    @Test
    public void namedGraphAsFetchGraph() {
        assertLoaded(em -> em.find(Book.class, 1, Map.of(FETCH_GRAPH, em.getEntityGraph("Book.publisher"))), false, true);
        assertLoaded(em -> em.find(Book.class, 1, Map.of(FETCH_GRAPH, "Book.publisher")), false, true);
        assertLoaded(em -> query(em).setHint(FETCH_GRAPH, em.getEntityGraph("Book.publisher")).getSingleResult(), false, true);
        assertLoaded(em -> query(em).setHint(FETCH_GRAPH, "Book.publisher").getSingleResult(), false, true);
        assertLoaded(em -> em.createNamedQuery("Book.fetchGraph", Book.class).getSingleResult(), false, true);
    }

    @Test
    public void graphDistributedOverMembers() {
        try (EntityManager em = emf.createEntityManager()) {
            Book book = em.find(Book.class, 1, Map.of(FETCH_GRAPH, em.getEntityGraph("Book.distributed")));
            PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
            assertFalse(util.isLoaded(book, "title"));
            assertTrue(util.isLoaded(book, "publisher"));
            assertTrue(util.isLoaded(book.getPublisher(), "name"));
            assertFalse(util.isLoaded(book.getPublisher(), "city"));
        }
    }

    @Test
    public void entityAgent() {
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertEquals("Publisher.name", agent.getEntityGraph("Publisher.name").getName());
            assertEquals(Set.of("Book.publisher", "Book.distributed", "Novel.genre"), names(agent.getEntityGraphs(Novel.class)));
            assertEquals(List.of(), agent.getEntityGraphs(Shop.class));
            Book book = agent.find(agent.getEntityGraph(Book.class, "Book.publisher"), 1);
            assertTrue(emf.getPersistenceUnitUtil().isLoaded(book, "publisher"));
            assertEquals("name", book.getPublisher().getName());
        }
    }

    @Test
    public void addedGraph() {
        for (EntityManagerFactory factory : List.of(emf, emf.unwrap(EntityManagerFactoryDelegate.class))) {
            try (EntityManager em = emf.createEntityManager()) {
                EntityGraph<Book> graph = em.createEntityGraph(Book.class);
                graph.addAttributeNodes("publisher");
                factory.addNamedEntityGraph("added", graph);
                // The unit has a copy.
                graph.addAttributeNodes("summary");
                // An existing graph is replaced.
                factory.addNamedEntityGraph("Book.publisher", graph);
            }
            try (EntityManager em = emf.createEntityManager()) {
                assertTrue(em.getEntityGraph("added").hasAttributeNode("publisher"));
                assertFalse(em.getEntityGraph("added").hasAttributeNode("summary"));
                assertTrue(em.getEntityGraph("Book.publisher").hasAttributeNode("summary"));
                assertFalse(em.getEntityGraph("Book.publisher").hasAttributeNode("title"));
                assertEquals(Set.of("added", "Book.publisher", "Book.distributed"), names(em.getEntityGraphs(Book.class)));
                assertTrue(emf.getNamedEntityGraphs(Book.class).containsKey("added"));
            }
            assertLoaded(em -> em.find(Book.class, 1, Map.of(LOAD_GRAPH, em.getEntityGraph("added"))), true, true);
            assertLoaded(em -> query(em).setHint(FETCH_GRAPH, em.getEntityGraph("added")).getSingleResult(), false, true);
        }
    }

    /** The name of a graph must be unique in the whole unit, not only in its member. */
    @Test
    public void sameNameInTwoMembers() throws Exception {
        closeFactory();
        // Another graph with the name in annotations would fail the static weaving of the test classes.
        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> createFactory(memberWithMappingFile(books, Shop.class), member(publishers, Publisher.class)));
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        assertTrue(messages.toString(), messages.toString().contains("Publisher.name"));
    }

    /** An entity in two members brings its graphs twice. */
    @Test
    public void sameEntityInTwoMembers() throws Exception {
        closeFactory();
        execute(books, "create table CNG_PUBLISHER (ID integer primary key, NAME varchar(255), CITY varchar(255))",
                "insert into CNG_PUBLISHER values (1, 'name', 'city')");
        emf = createFactory(member(books, Book.class, Novel.class, Publisher.class), member(publishers, Publisher.class, Shop.class));
        graphsByName();
        graphsByType();
        graphsOfFactory();
        graphDistributedOverMembers();
    }

    /**
     * If the members define a graph of an entity differently, the unit has the one of the member that it uses for the entity.
     * Graphs of other entities that refer to it use the same one.
     */
    @Test
    public void differentGraphsOfEntityInTwoMembers() throws Exception {
        execute(books, "create table CNG_PUBLISHER (ID integer primary key, NAME varchar(255), CITY varchar(255))",
                "insert into CNG_PUBLISHER values (1, 'name', 'city')");
        // The order of the members changes from factory to factory.
        for (int i = 0; i < 32; i++) {
            closeFactory();
            // The mapping file is in the member of the book, or in the other one.
            String changed = i % 2 == 0 ? books : publishers;
            emf = createFactory(changed.equals(books) ? memberWithMappingFile(books, Publisher.class, Book.class) : member(books, Publisher.class, Book.class),
                    changed.equals(publishers) ? memberWithMappingFile(publishers, Publisher.class) : member(publishers, Publisher.class));
            try (EntityManager em = emf.createEntityManager()) {
                boolean city = emf.unwrap(SessionBroker.class).getSessionForClass(Publisher.class).getName().equals(changed);
                EntityGraph<?> graph = em.getEntityGraph("Publisher.name");
                assertEquals(city, graph.hasAttributeNode("city"));
                assertEquals(!city, graph.hasAttributeNode("name"));
                // A graph that only the other member has isn't there, its attributes may not be mapped in the used one.
                assertEquals(city, emf.getNamedEntityGraphs(Publisher.class).containsKey("Mapped.graph"));

                Book book = em.find(Book.class, 1, Map.of(FETCH_GRAPH, em.getEntityGraph("Book.publisher")));
                PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
                assertTrue(util.isLoaded(book, "publisher"));
                assertEquals(city, util.isLoaded(book.getPublisher(), "city"));
                assertEquals(!city, util.isLoaded(book.getPublisher(), "name"));
            }
        }
    }

    private interface Reader {
        Book read(EntityManager em);
    }

    /** Checks with a new persistence context, and again when it is already in use. */
    private void assertLoaded(Reader reader, boolean summary, boolean publisher) {
        for (boolean active : new boolean[] {false, true}) {
            // An evicted object would be refreshed with all the attributes it had.
            emf.unwrap(Session.class).getIdentityMapAccessor().initializeAllIdentityMaps();
            try (EntityManager em = emf.createEntityManager()) {
                if (active) {
                    em.getTransaction().begin();
                    em.find(Shop.class, 1);
                }
                Book book = reader.read(em);
                PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
                assertEquals(summary, util.isLoaded(book, "summary"));
                assertEquals(publisher, util.isLoaded(book, "publisher"));
                assertEquals("title", book.getTitle());
                assertEquals("name", book.getPublisher().getName());
                if (active) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private static TypedQuery<Book> query(EntityManager em) {
        return em.createQuery("SELECT b FROM CompositeGraphBook b", Book.class);
    }

    private static Set<String> names(List<? extends EntityGraph<?>> graphs) {
        Set<String> names = graphs.stream().map(EntityGraph::getName).collect(Collectors.toSet());
        assertEquals(graphs.size(), names.size());
        return names;
    }

    private EntityManagerFactory createFactory(String... members) throws Exception {
        if (jar != null) {
            Files.delete(jar);
        }
        jar = Files.createTempFile("graph-members-", ".jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("META-INF/persistence.xml"));
            output.write(("""
                    <persistence xmlns="https://jakarta.ee/xml/ns/persistence"
                                 xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                                 xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence https://jakarta.ee/xml/ns/persistence/persistence_4_0.xsd"
                                 version="4.0">
                    """ + String.join("", members) + "</persistence>").getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            for (Map.Entry<Class<?>, String> graph : Map.of(Shop.class, "id", Publisher.class, "city").entrySet()) {
                output.putNextEntry(new JarEntry(mappingFile(graph.getKey())));
                output.write("""
                        <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="3.2">
                            <entity class="%1$s">
                                <named-entity-graph name="Publisher.name"><named-attribute-node name="%2$s"/></named-entity-graph>
                                <named-entity-graph name="Mapped.graph"><named-attribute-node name="%2$s"/></named-entity-graph>
                            </entity>
                        </entity-mappings>
                        """.formatted(graph.getKey().getName(), graph.getValue()).getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }

        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setPersistenceUnitName("graph-composite-" + UUID.randomUUID());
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

        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.ECLIPSELINK_SE_PUINFO, info);
        properties.put(PersistenceUnitProperties.WEAVING, "static");
        properties.put(PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES,
                Map.of(books, databaseProperties(books), publishers, databaseProperties(publishers)));
        return Persistence.createEntityManagerFactory(info.getPersistenceUnitName(), properties);
    }

    private static String member(String name, Class<?>... classes) {
        return """
                <persistence-unit name="%s" transaction-type="RESOURCE_LOCAL">
                    <provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>
                    %s
                    <exclude-unlisted-classes>true</exclude-unlisted-classes>
                    <validation-mode>NONE</validation-mode>
                    <properties><property name="eclipselink.composite-unit.member" value="true"/></properties>
                </persistence-unit>
                """.formatted(name, Stream.of(classes).map(type -> "<class>" + type.getName() + "</class>").collect(Collectors.joining()));
    }

    /** The mapping file gives the entity another graph with the name Publisher.name, and the graph Mapped.graph. */
    private static String memberWithMappingFile(String name, Class<?> entity, Class<?>... others) {
        Class<?>[] classes = Stream.concat(Stream.of(entity), Stream.of(others)).toArray(Class<?>[]::new);
        return member(name, classes).replaceFirst("<class>", "<mapping-file>" + mappingFile(entity) + "</mapping-file><class>");
    }

    private static String mappingFile(Class<?> entity) {
        return "META-INF/graph-of-" + entity.getSimpleName() + ".xml";
    }

    private static Map<String, Object> databaseProperties(String member) {
        return Map.of(PersistenceUnitProperties.JDBC_DRIVER, "org.h2.Driver",
                PersistenceUnitProperties.JDBC_URL, url(member),
                PersistenceUnitProperties.JDBC_USER, "sa",
                PersistenceUnitProperties.JDBC_PASSWORD, "");
    }

    private static String url(String member) {
        return "jdbc:h2:mem:" + member + ";DB_CLOSE_DELAY=-1";
    }

    private static void execute(String member, String... statements) throws Exception {
        try (Connection connection = DriverManager.getConnection(url(member), "sa", ""); Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }
}
