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
package org.eclipse.persistence.jpa.listeners;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels.Book;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels.BridgeListener;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels.CombinedListener;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels.DeclaredListener;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels.DerivedListener;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels.HierarchyListener;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels.Magazine;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels.MismatchListener;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels.Novel;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels.OverloadedListener;
import org.eclipse.persistence.jpa.listeners.model.ListenerModels.SeveralListener;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.logging.SessionLogEntry;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Entity listeners declared in persistence.xml, and their callback methods declared in orm.xml. */
public class TestEntityListenerXml {

    private static final String NOVEL = "<class>" + Novel.class.getName() + "</class>";

    private Path directory;

    @Before
    public void setUp() throws Exception {
        ListenerModels.CALLS.clear();
        directory = Files.createTempDirectory("entity-listener-xml-");
        Files.createDirectory(directory.resolve("META-INF"));
    }

    @After
    public void tearDown() throws Exception {
        for (String file : List.of("META-INF/persistence.xml", "META-INF/orm.xml", "META-INF", "project.bin", "")) {
            Files.deleteIfExists(directory.resolve(file));
        }
    }

    @Test
    public void testListenerInPersistenceXml() throws Exception {
        run(element(DeclaredListener.class), null, Map.of(), factory -> {
            assertCalls("declared-created");
            persist(factory, new Book());
            assertCallsInAnyOrder("declared-any", "declared-book");
            persist(factory, new Magazine());
            assertCalls("declared-any");
        });
    }

    @Test
    public void testListenerInPersistenceXmlAndClassIsCalledOnce() throws Exception {
        run("<class>" + DeclaredListener.class.getName() + "</class>" + element(DeclaredListener.class), null, Map.of(), factory -> {
            assertCalls("declared-created");
            persist(factory, new Magazine());
            assertCalls("declared-any");
        });
    }

    @Test
    public void testListenerInPersistenceXmlWithProjectCache() throws Exception {
        Map<String, Object> cache = Map.of(PersistenceUnitProperties.PROJECT_CACHE, "java-serialization",
                PersistenceUnitProperties.PROJECT_CACHE_FILE, directory.resolve("project.bin").toString());
        for (int i = 0; i < 2; i++) {
            run(element(DeclaredListener.class), null, cache, factory -> {
                assertCalls("declared-created");
                persist(factory, new Magazine());
                assertCalls("declared-any");
            });
            assertTrue(Files.size(directory.resolve("project.bin")) > 0);
        }
    }

    @Test
    public void testMissingListenerInPersistenceXml() {
        assertInvalid("<entity-listener>example.Missing</entity-listener>", null, ValidationException.UNABLE_TO_LOAD_CLASS);
    }

    @Test
    public void testOverloadedMethods() throws Exception {
        run("", listener(OverloadedListener.class, "<pre-persist method-name=\"onPersist\"/>"), Map.of(), factory -> {
            persist(factory, new Book());
            assertCalls("overloaded-book");
            persist(factory, new Magazine());
            assertCalls("overloaded-magazine");
        });
    }

    @Test
    public void testBridgeMethodIsNotAnOverload() throws Exception {
        run("", listener(BridgeListener.class, "<pre-persist method-name=\"onPersist\"/>"), Map.of(), factory -> {
            persist(factory, new Book());
            assertCalls("bridge-book");
            persist(factory, new Magazine());
            assertCalls();
        });
    }

    @Test
    public void testSeveralMethodsForOneEvent() throws Exception {
        run("", listener(SeveralListener.class, "<pre-persist method-name=\"first\"/><pre-persist method-name=\"second\"/>"
                + "<post-create method-name=\"factoryCreated\"/><post-create method-name=\"managerCreated\"/>"), Map.of(), factory -> {
            assertCalls("several-factory");
            persist(factory, new Book());
            assertCalls("several-manager", "several-first", "several-second");
            persist(factory, new Magazine());
            assertCalls("several-manager", "several-second");
        });
    }

    @Test
    public void testMethodNamedTwiceIsCalledOnce() throws Exception {
        run("", listener(SeveralListener.class, "<pre-persist method-name=\"first\"/><pre-persist method-name=\"first\"/>"), Map.of(), factory -> {
            persist(factory, new Book());
            assertCalls("several-first");
        });
    }

    @Test
    public void testTwoMethodsWithTheSameParameterTypeAreRejected() {
        assertInvalid("", listener(SeveralListener.class, "<pre-persist method-name=\"first\"/><pre-persist method-name=\"sameTypeAsFirst\"/>"),
                ValidationException.MULTIPLE_CALLBACK_METHODS_DEFINED);
    }

    @Test
    public void testTwoMethodsOfTheListenerHierarchyWithTheSameParameterTypeAreRejected() {
        assertInvalid("", listener(DerivedListener.class, "<pre-persist method-name=\"base\"/><pre-persist method-name=\"derived\"/>"),
                ValidationException.MULTIPLE_CALLBACK_METHODS_DEFINED);
    }

    /** The type of the entity counts, not the class that declares the listener. */
    @Test
    public void testOverloadsForSubclass() throws Exception {
        String callbacks = "<pre-persist method-name=\"onPersist\"/>";
        for (String orm : List.of(listener(HierarchyListener.class, callbacks), entity(Book.class, "", HierarchyListener.class, callbacks))) {
            run(NOVEL, orm, Map.of(), factory -> {
                persist(factory, new Book());
                assertCalls("hierarchy-book", "hierarchy-post-book");
                persist(factory, new Novel());
                assertCallsInAnyOrder("hierarchy-book", "hierarchy-novel", "hierarchy-post-book", "hierarchy-post-novel");
            });
        }
    }

    @Test
    public void testMethodWithoutApplicableEntityIsRejected() throws Exception {
        String text = "<pre-persist method-name=\"text\"/>";
        String magazine = "<pre-persist method-name=\"magazine\"/>";
        int errorCode = ValidationException.INVALID_ENTITY_LISTENER_CALLBACK_METHOD_ARGUMENTS;
        assertInvalid("", listener(MismatchListener.class, text), errorCode);
        assertInvalid("", entity(Book.class, "", MismatchListener.class, text), errorCode);
        assertInvalid("", entity(Book.class, "", MismatchListener.class, magazine), errorCode);
        run("", listener(MismatchListener.class, magazine), Map.of(), factory -> {
            persist(factory, new Book());
            assertCalls();
            persist(factory, new Magazine());
            assertCalls("mismatch-magazine");
        });
    }

    /** metadata-complete of an entity covers the annotations of the entity, not those of the listener. */
    @Test
    public void testListenerInPersistenceXmlWithCompleteEntity() throws Exception {
        String complete = " metadata-complete=\"true\" access=\"FIELD\"";
        run(element(DeclaredListener.class), entity(Book.class, complete, null, ""), Map.of(), factory -> {
            assertCalls("declared-created");
            persist(factory, new Book());
            assertCallsInAnyOrder("declared-any", "declared-book");
        });
        // The same with callback methods of the listener in XML.
        String callbacks = "<pre-persist method-name=\"xml\"/>";
        run(element(CombinedListener.class), entity(Book.class, complete, CombinedListener.class, callbacks), Map.of(), factory -> {
            persist(factory, new Book());
            assertPersistCalls("combined-other", "combined-post", "combined-xml");
        });
    }

    @Test
    public void testListenerInPersistenceXmlAndMappingFile() throws Exception {
        String callbacks = "<pre-persist method-name=\"xml\"/>";
        for (String orm : List.of(listener(CombinedListener.class, callbacks), entity(Book.class, "", CombinedListener.class, callbacks))) {
            run(NOVEL + element(CombinedListener.class), orm, Map.of(), factory -> {
                for (Book book : List.of(new Book(), new Novel())) {
                    persist(factory, book);
                    assertPersistCalls("combined-other", "combined-post", "combined-xml");
                }
                persist(factory, new Magazine());
                assertPersistCalls("combined-other");
            });
        }
        // The default listener of the mapping file is excluded, the listener of persistence.xml is not a default listener.
        String orm = listener(CombinedListener.class, callbacks).replace("</entity-mappings>",
                "<entity class=\"" + Book.class.getName() + "\"><exclude-default-listeners/></entity></entity-mappings>");
        run(element(CombinedListener.class), orm, Map.of(), factory -> {
            persist(factory, new Book());
            assertPersistCalls("combined-other", "combined-post", "combined-xml");
        });
    }

    @Test
    public void testMissingMethodIsRejected() {
        assertInvalid("", listener(SeveralListener.class, "<pre-persist method-name=\"first\"/><pre-persist method-name=\"missing\"/>"),
                ValidationException.INVALID_CALLBACK_METHOD);
        assertInvalid("", listener(SeveralListener.class, "<post-create method-name=\"factoryCreated\"/><post-create method-name=\"missing\"/>"),
                ValidationException.INVALID_CALLBACK_METHOD);
    }

    @Test
    public void testAnnotationsAndXmlTogether() throws Exception {
        run("", listener(CombinedListener.class, "<pre-persist method-name=\"xml\"/><post-create method-name=\"xmlCreated\"/>"), Map.of(), factory -> {
            persist(factory, new Book());
            assertCalls("combined-manager", "combined-xml", "combined-other", "combined-post");
            persist(factory, new Magazine());
            assertCalls("combined-manager", "combined-other");
            try (EntityAgent agent = factory.createEntityAgent()) {
                assertCalls("combined-agent");
            }
        });
    }

    /** The specification allows one method for an event and parameter type, so the user has to know which one is used. */
    @Test
    public void testIgnoredAnnotatedMethodIsLoggedOnce() throws Exception {
        assertEquals(List.of(
                ignored("PrePersist", "annotatedSameType", "xml", Book.class),
                ignored("PostCreate", "created", "xmlCreated", EntityManager.class)),
                warnings("<pre-persist method-name=\"xml\"/><post-create method-name=\"xmlCreated\"/>"));
        // The annotated method itself, and a method for another parameter type.
        assertEquals(List.of(), warnings("<pre-persist method-name=\"annotatedOtherType\"/><post-create method-name=\"created\"/>"));
    }

    private List<String> warnings(String callbacks) throws Exception {
        WarningLog.MESSAGES.clear();
        run("", listener(CombinedListener.class, callbacks), Map.of(PersistenceUnitProperties.LOGGING_LOGGER, WarningLog.class.getName(),
                PersistenceUnitProperties.LOGGING_LEVEL, "WARNING"), factory -> { });
        return List.copyOf(WarningLog.MESSAGES);
    }

    private static String ignored(String event, String method, String xmlMethod, Class<?> parameter) {
        return "Ignoring the method [" + method + "] annotated with [jakarta.persistence." + event + "] on the entity listener class ["
                + CombinedListener.class.getName() + "], because the XML descriptor names the method [" + xmlMethod
                + "] for the same event and the same parameter type [" + parameter.getName() + "].";
    }

    /** Keeps the warnings about ignored methods, without the explanation in the second sentence. */
    public static class WarningLog extends AbstractSessionLog {
        static final List<String> MESSAGES = new CopyOnWriteArrayList<>();

        @Override
        public void log(SessionLogEntry entry) {
            String message = formatMessage(entry);
            if (entry.getLevel() == SessionLog.WARNING && message.startsWith("Ignoring the method")) {
                MESSAGES.add(message.substring(0, message.indexOf(" An entity listener class")));
            }
        }
    }

    private static String element(Class<?> listener) {
        return "<entity-listener>" + listener.getName() + "</entity-listener>";
    }

    private static String listener(Class<?> listener, String callbacks) {
        return "<entity-mappings xmlns=\"https://jakarta.ee/xml/ns/persistence/orm\" version=\"4.0\">"
                + "<persistence-unit-metadata><persistence-unit-defaults><entity-listeners>"
                + "<entity-listener class=\"" + listener.getName() + "\">" + callbacks + "</entity-listener>"
                + "</entity-listeners></persistence-unit-defaults></persistence-unit-metadata></entity-mappings>";
    }

    private static String entity(Class<?> entity, String attributes, Class<?> listener, String callbacks) {
        return "<entity-mappings xmlns=\"https://jakarta.ee/xml/ns/persistence/orm\" version=\"4.0\">"
                + "<entity class=\"" + entity.getName() + "\"" + attributes + ">"
                + (listener == null ? "" : "<entity-listeners><entity-listener class=\"" + listener.getName() + "\">" + callbacks
                        + "</entity-listener></entity-listeners>")
                + "<attributes><id name=\"id\"/></attributes></entity></entity-mappings>";
    }

    private static void persist(EntityManagerFactory factory, Object entity) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            em.persist(entity);
            em.flush();
            em.getTransaction().rollback();
        }
    }

    private static void assertCalls(String... calls) {
        assertEquals(List.of(calls), List.copyOf(ListenerModels.CALLS));
        ListenerModels.CALLS.clear();
    }

    /** Reflection returns the methods of a class in no particular order. */
    private static void assertCallsInAnyOrder(String... calls) {
        assertEquals(List.of(calls), ListenerModels.CALLS.stream().sorted().toList());
        ListenerModels.CALLS.clear();
    }

    /** The calls without those for the entity manager. */
    private static void assertPersistCalls(String... calls) {
        ListenerModels.CALLS.removeIf(call -> call.startsWith("combined-manager"));
        assertCallsInAnyOrder(calls);
    }

    private void assertInvalid(String unitElements, String orm, int errorCode) {
        Throwable failure = assertThrows(RuntimeException.class, () -> run(unitElements, orm, Map.of(), factory -> { }));
        while (failure != null && !(failure instanceof ValidationException validation && validation.getErrorCode() == errorCode)) {
            failure = failure.getCause();
        }
        assertTrue("No ValidationException " + errorCode, failure != null);
    }

    /** The class and entity-listener elements stand on different sides of exclude-unlisted-classes. */
    private void run(String unitElements, String orm, Map<String, Object> properties, Consumer<EntityManagerFactory> test)
            throws Exception {
        int listener = unitElements.indexOf("<entity-listener>");
        String classes = listener < 0 ? unitElements : unitElements.substring(0, listener);
        String listeners = listener < 0 ? "" : unitElements.substring(listener);
        String name = "entity-listener-xml-" + UUID.randomUUID();
        Files.writeString(directory.resolve("META-INF/persistence.xml"),
                "<persistence xmlns=\"https://jakarta.ee/xml/ns/persistence\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\""
                + " xsi:schemaLocation=\"https://jakarta.ee/xml/ns/persistence persistence_4_0.xsd\" version=\"4.0\"><persistence-unit name=\"" + name + "\">"
                + "<provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>"
                + "<class>" + Book.class.getName() + "</class><class>" + Magazine.class.getName() + "</class>" + classes
                + "<exclude-unlisted-classes>true</exclude-unlisted-classes>" + listeners
                + "</persistence-unit></persistence>");
        if (orm != null) {
            Files.writeString(directory.resolve("META-INF/orm.xml"), orm);
        }
        Map<String, Object> all = new HashMap<>(properties);
        all.put("jakarta.persistence.jdbc.url", "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1");
        all.put("jakarta.persistence.jdbc.driver", "org.h2.Driver");
        all.put("jakarta.persistence.schema-generation.database.action", "create");
        all.put("jakarta.persistence.validation.mode", "NONE");
        all.put(PersistenceUnitProperties.WEAVING, "false");
        all.putIfAbsent(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        all.put(PersistenceUnitProperties.TARGET_DATABASE, "org.eclipse.persistence.platform.database.H2Platform");
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader loader = new URLClassLoader(new URL[] {directory.toUri().toURL()}, original)) {
            Thread.currentThread().setContextClassLoader(loader);
            try (EntityManagerFactory factory = Persistence.createEntityManagerFactory(name, all)) {
                factory.unwrap(JpaEntityManagerFactory.class).getServerSession();
                test.accept(factory);
            }
        } finally {
            Thread.currentThread().setContextClassLoader(original);
            ListenerModels.CALLS.clear();
        }
    }
}
