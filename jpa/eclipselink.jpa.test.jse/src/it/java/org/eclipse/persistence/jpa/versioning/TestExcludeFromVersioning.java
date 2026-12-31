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
package org.eclipse.persistence.jpa.versioning;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.RollbackException;
import jakarta.persistence.SchemaManagementAction;
import jakarta.persistence.ValidationMode;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.versioning.model.VersioningModels;
import org.eclipse.persistence.jpa.versioning.model.XmlVersioningModels;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/** {@code @ExcludedFromVersioning} and exclude-from-versioning in orm.xml for every kind of attribute. */
@RunWith(Parameterized.class)
public class TestExcludeFromVersioning {

    @Parameters(name = "{0}")
    public static List<Class<?>> models() {
        return List.of(VersioningModels.class, XmlVersioningModels.class);
    }

    private final Class<?> record;
    private final Class<?> item;
    private final Class<?> place;
    private EntityManagerFactory factory;

    public TestExcludeFromVersioning(Class<?> models) throws Exception {
        record = Class.forName(models.getName() + "$Record");
        item = Class.forName(models.getName() + "$Item");
        place = Class.forName(models.getName() + "$Place");
    }

    @Before
    public void setUp() {
        createFactory(record == XmlVersioningModels.Record.class ? "META-INF/exclude-from-versioning.xml" : null);
    }

    private void createFactory(String mappingFile) {
        String name = "exclude-from-versioning-" + UUID.randomUUID();
        PersistenceConfiguration configuration = new PersistenceConfiguration(name)
                .provider("org.eclipse.persistence.jpa.PersistenceProvider")
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL)
                .validationMode(ValidationMode.NONE)
                .schemaManagementDatabaseAction(SchemaManagementAction.CREATE)
                .managedClass(record).managedClass(item).managedClass(place)
                .property(PersistenceConfiguration.JDBC_URL, "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1")
                .property(PersistenceConfiguration.JDBC_DRIVER, "org.h2.Driver")
                .property(PersistenceUnitProperties.TARGET_DATABASE, "org.eclipse.persistence.platform.database.H2Platform")
                .property(PersistenceUnitProperties.WEAVING, "false")
                .property(PersistenceUnitProperties.LOGGING_LEVEL, "OFF");
        if (mappingFile != null) {
            configuration.mappingFile(mappingFile);
        }
        factory = configuration.createEntityManagerFactory();
        factory.runInTransaction(em -> {
            for (long id = 1; id <= 2; id++) {
                Object target = create(item);
                set(target, "id", id);
                em.persist(target);
            }
            persistRecord(em);
        });
    }

    private void persistRecord(EntityManager em) {
        Object entity = create(record);
        set(entity, "id", 1L);
        set(entity, "name", "name");
        set(entity, "place", place("city", "hint"));
        set(entity, "hiddenPlace", place("city", "hint"));
        em.persist(entity);
    }

    @After
    public void tearDown() {
        factory.close();
    }

    /** The excluded attributes, each with a change of it. */
    private Map<String, Consumer<Object>> excludedChanges(Object target) {
        Map<String, Consumer<Object>> changes = new LinkedHashMap<>();
        changes.put("note", entity -> set(entity, "note", "changed"));
        changes.put("place", entity -> set(get(entity, "place"), "hint", "changed"));
        changes.put("hiddenPlace", entity -> set(get(entity, "hiddenPlace"), "city", "changed"));
        for (String toOne : List.of("manyToOne", "oneToOne", "oneToOneTable")) {
            changes.put(toOne, entity -> set(entity, toOne, target));
        }
        for (String toMany : List.of("oneToManyTable", "oneToManyColumn", "manyToMany")) {
            changes.put(toMany, entity -> add(entity, toMany, target));
        }
        changes.put("nicknames", entity -> add(entity, "nicknames", "changed"));
        changes.put("visits", entity -> add(entity, "visits", place("changed", null)));
        changes.put("settings", entity -> settings(entity).put("key", "changed"));
        return changes;
    }

    private Map<String, Consumer<Object>> versionedChanges(Object target) {
        Map<String, Consumer<Object>> changes = new LinkedHashMap<>();
        changes.put("name", entity -> set(entity, "name", "changed"));
        changes.put("place", entity -> set(get(entity, "place"), "city", "changed"));
        changes.put("tags", entity -> add(entity, "tags", "changed"));
        changes.put("links", entity -> add(entity, "links", target));
        return changes;
    }

    @Test
    public void testExcludedAttributesKeepTheVersion() {
        for (String attribute : excludedChanges(null).keySet()) {
            int version = version();
            String before = state(attribute);
            factory.runInTransaction(em -> excludedChanges(em.find(item, 1L)).get(attribute).accept(em.find(record, 1L)));
            assertEquals(attribute, version, version());
            assertTrue(attribute + " was not written", !before.equals(state(attribute)));
        }
    }

    @Test
    public void testOtherAttributesIncrementTheVersion() {
        for (String attribute : versionedChanges(null).keySet()) {
            int version = version();
            factory.runInTransaction(em -> versionedChanges(em.find(item, 1L)).get(attribute).accept(em.find(record, 1L)));
            assertEquals(attribute, version + 1, version());
        }
    }

    @Test
    public void testExcludedAndOtherAttributesTogether() {
        List<String> versioned = new ArrayList<>(versionedChanges(null).keySet());
        int i = 0;
        for (String excluded : excludedChanges(null).keySet()) {
            String other = i < versioned.size() ? versioned.get(i) : "name";
            int step = i++;
            int version = version();
            factory.runInTransaction(em -> {
                Object entity = em.find(record, 1L);
                excludedChanges(em.find(item, 1L)).get(excluded).accept(entity);
                versionedChanges(em.find(item, 1L)).get(other).accept(entity);
                if (step >= versioned.size()) {
                    set(entity, "name", "name" + step);
                }
            });
            assertEquals(excluded + " and " + other, version + 1, version());
        }
    }

    @Test
    public void testConcurrentChangesOfExcludedAttributes() {
        for (String attribute : excludedChanges(null).keySet()) {
            int version = version();
            factory.runInTransaction(first -> {
                Object entity = first.find(record, 1L);
                // Read everything before the other transaction changes it.
                state(entity);
                factory.runInTransaction(second -> set(second.find(record, 1L), "note", "second " + attribute));
                excludedChanges(first.find(item, 1L)).get(attribute).accept(entity);
            });
            assertEquals(attribute, version, version());
        }
    }

    @Test
    public void testConcurrentChangeOfAnotherAttributeIsDetected() {
        RollbackException failure = assertThrows(RollbackException.class, () -> factory.runInTransaction(first -> {
            Object entity = first.find(record, 1L);
            factory.runInTransaction(second -> set(second.find(record, 1L), "name", "second"));
            set(entity, "note", "first");
        }));
        assertTrue(String.valueOf(failure.getCause()), failure.getCause() instanceof OptimisticLockException);
    }

    /** The version is checked for a change that does not increment it. */
    @Test
    public void testConcurrentChangeIsDetectedWithAnyExcludedAttribute() {
        for (String attribute : excludedChanges(null).keySet()) {
            int version = version();
            String before = state(attribute);
            RollbackException failure = assertThrows(attribute, RollbackException.class, () -> factory.runInTransaction(first -> {
                Object entity = first.find(record, 1L);
                state(entity);
                factory.runInTransaction(second -> set(second.find(record, 1L), "name", "second " + attribute));
                excludedChanges(first.find(item, 1L)).get(attribute).accept(entity);
            }));
            assertTrue(attribute + ": " + failure.getCause(), failure.getCause() instanceof OptimisticLockException);
            assertEquals(attribute, version + 1, version());
            assertEquals(attribute, before, state(attribute));
        }
    }

    /** Another locked entity must not switch off the version check or the increment. */
    @Test
    public void testLockOfAnotherEntity() {
        RollbackException failure = assertThrows(RollbackException.class, () -> factory.runInTransaction(first -> {
            Object entity = first.find(record, 1L);
            first.find(item, 1L, LockModeType.OPTIMISTIC);
            factory.runInTransaction(second -> set(second.find(record, 1L), "name", "second"));
            add(entity, "nicknames", "first");
        }));
        assertTrue(String.valueOf(failure.getCause()), failure.getCause() instanceof OptimisticLockException);
        int version = version();
        factory.runInTransaction(em -> {
            em.find(item, 1L, LockModeType.OPTIMISTIC);
            add(em.find(record, 1L), "tags", "changed");
        });
        assertEquals(version + 1, version());
    }

    /** A flush of changes that don't increment the version must not hide a later change or lock that does. */
    @Test
    public void testFlushOfExcludedAttribute() {
        for (String attribute : excludedChanges(null).keySet()) {
            for (LockModeType lock : List.of(LockModeType.NONE, LockModeType.OPTIMISTIC)) {
                afterFlush(attribute, lock, 1, (em, entity) -> set(entity, "name", "changed"));
                afterFlush(attribute, lock, 1, (em, entity) -> add(entity, "tags", "changed"));
                afterFlush(attribute, lock, 1, (em, entity) -> em.lock(entity, LockModeType.OPTIMISTIC_FORCE_INCREMENT));
                afterFlush(attribute, lock, 0, (em, entity) -> { });
            }
        }
    }

    private void afterFlush(String attribute, LockModeType lock, int increment, BiConsumer<EntityManager, Object> change) {
        factory.runInTransaction(em -> em.remove(em.find(record, 1L)));
        factory.runInTransaction(this::persistRecord);
        int version = version();
        String before = state(attribute);
        factory.runInTransaction(em -> {
            Object entity = em.find(record, 1L, lock);
            excludedChanges(em.find(item, 2L)).get(attribute).accept(entity);
            em.flush();
            change.accept(em, entity);
        });
        assertTrue(attribute + " was not written", !before.equals(state(attribute)));
        assertEquals(attribute + " with " + lock, version + increment, version());
    }

    /** One increment in a transaction is enough for a locked entity. */
    @Test
    public void testFlushOfVersionedAttribute() {
        for (LockModeType lock : List.of(LockModeType.OPTIMISTIC, LockModeType.OPTIMISTIC_FORCE_INCREMENT)) {
            int version = version();
            factory.runInTransaction(em -> {
                Object entity = em.find(record, 1L, lock);
                set(entity, "name", "first " + lock);
                em.flush();
                set(entity, "name", "second " + lock);
                add(entity, "nicknames", "second " + lock);
            });
            assertEquals(lock.name(), version + 1, version());
        }
    }

    /** The defaults of a mapping element in orm.xml apply instead of the annotations of the attribute. */
    @Test
    public void testMappingInXmlReplacesTheAnnotation() {
        assumeTrue(record == VersioningModels.Record.class);
        factory.close();
        createFactory("META-INF/exclude-from-versioning-override.xml");
        int version = version();
        factory.runInTransaction(em -> set(em.find(record, 1L), "note", "changed"));
        assertEquals(version + 1, version());
        factory.runInTransaction(em -> add(em.find(record, 1L), "nicknames", "changed"));
        assertEquals("nicknames is not in orm.xml", version + 1, version());
    }

    @Test
    public void testForcedIncrement() {
        int version = version();
        factory.runInTransaction(em -> {
            Object entity = em.find(record, 1L, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
            add(entity, "nicknames", "forced");
        });
        assertEquals(version + 1, version());
    }

    @Test
    public void testEntityAgent() {
        for (String attribute : List.of("note", "place", "hiddenPlace", "manyToOne", "oneToOne")) {
            int version = version();
            String before = state(attribute);
            update(excludedChanges(target()).get(attribute));
            assertEquals(attribute, version, version());
            assertTrue(attribute + " was not written", !before.equals(state(attribute)));
        }
        for (String attribute : List.of("name", "place")) {
            int version = version();
            update(versionedChanges(null).get(attribute));
            assertEquals(attribute, version + 1, version());
        }
    }

    private void update(Consumer<Object> change) {
        try (EntityAgent agent = factory.createEntityAgent()) {
            agent.getTransaction().begin();
            Object entity = agent.get(record, 1L);
            change.accept(entity);
            agent.update(entity);
            agent.getTransaction().commit();
        }
    }

    private Object target() {
        return factory.callInTransaction(em -> em.find(item, 1L));
    }

    private int version() {
        factory.getCache().evictAll();
        return factory.callInTransaction(em -> (int) get(em.find(record, 1L), "version"));
    }

    private String state(String attribute) {
        factory.getCache().evictAll();
        return factory.callInTransaction(em -> text(get(em.find(record, 1L), attribute)));
    }

    private String state(Object entity) {
        StringBuilder text = new StringBuilder();
        excludedChanges(null).keySet().forEach(attribute -> text.append(text(get(entity, attribute))));
        return text.toString();
    }

    private String text(Object value) {
        if (value != null && value.getClass() == place) {
            return get(value, "city") + "/" + get(value, "hint");
        }
        if (value instanceof Collection<?> values) {
            return values.stream().map(this::text).toList().toString();
        }
        if (value instanceof Map<?, ?> values) {
            return new HashMap<>(values).toString();
        }
        return value != null && value.getClass() == item ? "item " + get(value, "id") : String.valueOf(value);
    }

    private Object place(String city, String hint) {
        Object value = create(place);
        set(value, "city", city);
        set(value, "hint", hint);
        return value;
    }

    private static Object create(Class<?> type) {
        try {
            return type.getConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Object get(Object object, String field) {
        try {
            return object.getClass().getField(field).get(object);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void set(Object object, String field, Object value) {
        try {
            object.getClass().getField(field).set(object, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static void add(Object object, String field, Object value) {
        ((Collection<Object>) get(object, field)).add(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> settings(Object entity) {
        return (Map<String, String>) get(entity, "settings");
    }
}
