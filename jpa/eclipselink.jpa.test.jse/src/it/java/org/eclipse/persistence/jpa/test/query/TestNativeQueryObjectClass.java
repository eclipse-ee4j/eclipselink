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
package org.eclipse.persistence.jpa.test.query;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityHandler;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.TypedQueryReference;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.Temporal;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.NativeObjectItem;
import org.eclipse.persistence.jpa.test.query.model.NativeObjectResults;
import org.eclipse.persistence.jpa.test.query.model.NativeObjectRoot;
import org.eclipse.persistence.queries.ReadQuery;
import org.eclipse.persistence.queries.ResultSetMappingQuery;
import org.eclipse.persistence.queries.SQLResultSetMapping;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * Native queries with the result type {@code Object}. A row with one column is the value of that column, a row
 * with several columns is an {@code Object[]}. A declared result class or mapping stays in effect for {@code Object}
 * and for other supertypes of the declared result.
 */
@RunWith(EmfRunner.class)
public class TestNativeQueryObjectClass {

    private static final String COLUMN = "SELECT NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID";
    private static final String COLUMNS = "SELECT ID, NAME FROM NATIVE_OBJECT_ITEM ORDER BY ID";

    @Emf(name = "native-query-object-class", createTables = DDLGen.DROP_CREATE,
            classes = {NativeObjectItem.class, NativeObjectResults.Base.class, NativeObjectResults.Queries.class,
                    NativeObjectRoot.class, NativeObjectRoot.Leaf.class, NativeObjectRoot.Sibling.class,
                    NativeObjectResults.Summarized.class})
    private EntityManagerFactory emf;

    @Before
    public void seed() {
        emf.runInTransaction(em -> {
            em.createStatement("delete from NativeObjectItem").execute();
            em.persist(new NativeObjectItem(1, "first"));
            em.persist(new NativeObjectItem(2, "second"));
            em.createStatement("delete from NativeObjectRoot").execute();
            em.persist(new NativeObjectRoot.Leaf(1));
            em.persist(new NativeObjectRoot.Sibling(2));
            em.createStatement("delete from NativeObjectSummarized").execute();
            em.persist(new NativeObjectResults.Summarized(1, "first"));
        });
    }

    private void withHandlers(Consumer<EntityHandler> assertions) {
        try (EntityManager em = emf.createEntityManager()) {
            assertions.accept(em);
        }
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertions.accept(agent);
        }
    }

    private static void assertNames(TypedQuery<Object> query) {
        assertEquals(List.of("first", "second"), query.getResultList());
    }

    private static void assertRows(TypedQuery<Object> query) {
        List<Object> rows = query.getResultList();
        assertEquals(2, rows.size());
        for (int i = 0; i < 2; i++) {
            Object[] row = (Object[]) rows.get(i);
            assertEquals(2, row.length);
            assertEquals(i + 1, ((Number) row[0]).intValue());
            assertEquals(i == 0 ? "first" : "second", row[1]);
        }
    }

    @Test
    public void namedQueryWithoutDeclaredResult() {
        withHandlers(handler -> {
            assertNames(handler.createNamedQuery("NativeObjectItem.column", Object.class));
            assertRows(handler.createNamedQuery("NativeObjectItem.columns", Object.class));
        });
    }

    @Test
    public void namedQueryKeepsParametersAndHints() {
        withHandlers(handler -> {
            for (int id = 1; id <= 2; id++) {
                assertEquals(id == 1 ? "first" : "second",
                        handler.createNamedQuery("NativeObjectItem.parameter", Object.class)
                                .setParameter(1, id).getSingleResult());
            }
            assertEquals(List.of("first"),
                    handler.createNamedQuery("NativeObjectItem.hint", Object.class).getResultList());
        });
    }

    @Test
    public void optionsDoNotChangeTheNamedQuery() {
        withHandlers(handler -> {
            assertEquals(List.of("second"), handler.createNamedQuery("NativeObjectItem.column", Object.class)
                    .setFirstResult(1).setMaxResults(1).setHint("eclipselink.jdbc.fetch-size", 1).getResultList());
            TypedQuery<Object> next = handler.createNamedQuery("NativeObjectItem.column", Object.class);
            assertTrue(next.getHints().isEmpty());
            assertNames(next);
        });
    }

    @Test
    public void namedQueryDeclaredWithObject() {
        withHandlers(handler -> {
            assertEquals(List.of("first", "second"), handler.createNamedQuery("NativeObjectItem.object").getResultList());
            assertNames(handler.createNamedQuery("NativeObjectItem.object", Object.class));
            assertRows(handler.createNamedQuery("NativeObjectItem.objects", Object.class));
            assertNames(handler.createQuery(emf.getNamedQueries(Object.class).get("NativeObjectItem.object")));
        });
    }

    @Test
    public void methodReturningObjects() {
        withHandlers(handler -> assertNames(handler.createNamedQuery(
                NativeObjectResults.Queries.class.getCanonicalName() + "#names()", Object.class)));
    }

    @Test
    public void declaredResultStaysInEffect() {
        withHandlers(handler -> {
            List<Object> entities = handler.createNamedQuery("NativeObjectItem.entity", Object.class).getResultList();
            assertEquals(List.of("first", "second"),
                    entities.stream().map(entity -> ((NativeObjectItem) entity).getName()).toList());
            assertEquals(List.of(new NativeObjectResults.Row(1, "first"), new NativeObjectResults.Row(2, "second")),
                    handler.createNamedQuery("NativeObjectItem.record", Object.class).getResultList());
            assertNames(handler.createNamedQuery("NativeObjectItem.mapping", Object.class));
        });
    }

    @Test
    public void supertypeOfDeclaredResult() {
        withHandlers(handler -> {
            for (String name : List.of("NativeObjectItem.entity", "NativeObjectItem.record")) {
                assertEquals(List.of("first", "second"),
                        handler.createNamedQuery(name, NativeObjectResults.Named.class).getResultList()
                                .stream().map(NativeObjectResults.Named::getName).toList());
            }
            for (NativeObjectResults.Base item : handler.createNamedQuery("NativeObjectItem.entity",
                    NativeObjectResults.Base.class).getResultList()) {
                assertEquals(NativeObjectItem.class, item.getClass());
            }
            assertEquals(List.of(new NativeObjectResults.Row(1, "first"), new NativeObjectResults.Row(2, "second")),
                    handler.createNamedQuery("NativeObjectItem.record", Record.class).getResultList());
            assertEquals(List.of("first", "second"),
                    handler.createNamedQuery("NativeObjectItem.string", CharSequence.class).getResultList());
            assertEquals(List.of(1L, 2L),
                    handler.createNamedQuery("NativeObjectItem.long", Comparable.class).getResultList());
            for (Class<?> type : List.of(Comparable.class, Serializable.class, Integer.class, int.class)) {
                assertEquals(List.of(1, 2), handler.createNamedQuery("NativeObjectItem.int", type).getResultList());
            }
        });
    }

    @Test
    public void classBetweenEntities() {
        withHandlers(handler -> assertEquals(List.of(NativeObjectRoot.Leaf.class),
                handler.createNamedQuery("NativeObjectRoot.leaves", NativeObjectRoot.Middle.class).getResultList()
                        .stream().map(Object::getClass).toList()));
    }

    @Test
    public void concreteClassBetweenEntities() {
        // has a constructor for the columns, but is taken for an entity, because it extends one
        Consumer<EntityHandler> leaf = handler -> assertEquals(NativeObjectRoot.Leaf.class,
                handler.createNamedQuery("NativeObjectRoot.leaves", NativeObjectRoot.ConcreteMiddle.class)
                        .getSingleResult().getClass());
        withHandlers(leaf);
        // the session of an active persistence context finds descriptors in another way
        emf.runInTransaction(em -> {
            em.find(NativeObjectRoot.class, 1);
            leaf.accept(em);
        });
    }

    @Test
    public void declaredEntityStaysManaged() {
        try (EntityManager em = emf.createEntityManager()) {
            for (NativeObjectResults.Base item : em.createNamedQuery("NativeObjectItem.entity",
                    NativeObjectResults.Base.class).getResultList()) {
                assertTrue(em.contains(item));
            }
        }
    }

    @Test
    public void parentEntityOverridesDeclaredEntity() {
        withHandlers(handler -> assertEquals(List.of(NativeObjectRoot.Leaf.class, NativeObjectRoot.Sibling.class),
                handler.createNamedQuery("NativeObjectRoot.all", NativeObjectRoot.class).getResultList()
                        .stream().map(Object::getClass).toList()));
    }

    @Test
    public void resultClassOverridesDeclaredResult() {
        withHandlers(handler -> {
            // Parent takes the columns itself, although a Child is a Parent, too
            for (NativeObjectResults.Parent parent : handler.createNamedQuery("NativeObjectItem.child",
                    NativeObjectResults.Parent.class).getResultList()) {
                assertEquals(NativeObjectResults.Parent.class, parent.getClass());
            }
            assertEquals(List.of(new NativeObjectResults.Row(1, "first"), new NativeObjectResults.Row(2, "second")),
                    handler.createNamedQuery("NativeObjectItem.entity", NativeObjectResults.Row.class).getResultList());
            assertEquals("first", handler.createNamedQuery("NativeObjectItem.record", NativeObjectItem.class)
                    .getResultList().get(0).getName());
            assertEquals("first", handler.createNamedQuery("NativeObjectItem.entity", Object[].class)
                    .getResultList().get(0)[1]);
        });
    }

    @Test
    public void superclassOverridesDeclaredEntity() {
        withHandlers(handler -> {
            NativeObjectResults.Summary summary = handler.createNamedQuery("NativeObjectSummarized.all",
                    NativeObjectResults.Summary.class).getSingleResult();
            assertEquals(NativeObjectResults.Summary.class, summary.getClass());
            assertEquals("1 first", summary.label);
            // these can't be constructed from the columns
            for (Class<?> type : List.of(NativeObjectResults.EmptySummary.class, NativeObjectResults.AbstractSummary.class)) {
                assertEquals(NativeObjectResults.Summarized.class,
                        handler.createNamedQuery("NativeObjectSummarized.all", type).getSingleResult().getClass());
            }
        });
    }

    @Test
    public void objectArrayOverridesDeclaredArray() {
        withHandlers(handler -> {
            assertArrayEquals(new Object[] {"first"},
                    handler.createNamedQuery("NativeObjectItem.characters", Object[].class).getResultList().get(0));
            for (Class<?> type : List.of(Object.class, Serializable.class, Character[].class)) {
                assertArrayEquals(new Character[] {'f', 'i', 'r', 's', 't'}, (Character[]) handler
                        .createNamedQuery("NativeObjectItem.characters", type).getResultList().get(0));
            }
        });
    }

    @Test
    public void numberOverridesDeclaredNumber() {
        withHandlers(handler -> {
            for (String name : List.of("NativeObjectItem.decimalAsInteger", "NativeObjectItem.decimalAsInt")) {
                // not converted to the declared type, which would cut off the decimals
                Number number = handler.createNamedQuery(name, Number.class).getSingleResult();
                assertEquals(1.75, number.doubleValue(), 0);
                assertEquals(1, handler.createNamedQuery(name, Comparable.class).getSingleResult());
            }
        });
    }

    @Test
    public void temporalOverridesDeclaredTemporal() {
        assumeTrue("Needs TIMESTAMP WITH TIME ZONE", emf.unwrap(DatabaseSession.class).getPlatform().isH2());
        withHandlers(handler -> {
            // the offset would be lost in the declared LocalDateTime
            assertEquals(OffsetDateTime.parse("2024-06-03T12:15:30+02:00"),
                    handler.createNamedQuery("NativeObjectItem.offset", Temporal.class).getSingleResult());
            assertEquals(LocalDateTime.class,
                    handler.createNamedQuery("NativeObjectItem.offset", Object.class).getSingleResult().getClass());
        });
    }

    @Test
    public void unwrappedQueryIsIndependent() {
        Map<String, List<Class<?>>> queries = Map.of(
                "NativeObjectItem.column", List.of(Object.class, String.class),
                "NativeObjectItem.characters", List.of(Character[].class, Serializable.class, Object.class),
                "NativeObjectItem.int", List.of(int.class, Integer.class, Comparable.class, Object.class),
                "NativeObjectItem.object", List.of(Object.class),
                "NativeObjectItem.record", List.of(NativeObjectResults.Row.class, Record.class, Object.class),
                "NativeObjectItem.entity", List.of(NativeObjectItem.class, NativeObjectResults.Named.class,
                        NativeObjectResults.Base.class, Object.class),
                "NativeObjectItem.mapping", List.of(String.class, Object.class));
        withHandlers(handler -> queries.forEach((name, types) -> {
            for (Class<?> type : types) {
                ReadQuery query = handler.createNamedQuery(name, type).unwrap(ReadQuery.class);
                query.setMaxRows(1);
                query.addArgument("added");
                query.setProperty("added", true);
                if (query instanceof ResultSetMappingQuery mapped) {
                    mapped.addSQLResultSetMapping(new SQLResultSetMapping("added"));
                }
                withHandlers(other -> {
                    TypedQuery<?> next = other.createNamedQuery(name, type);
                    assertEquals(name + " " + type, 2, next.getResultList().size());
                    assertTrue(next.getParameters().isEmpty());
                    assertNull(next.unwrap(ReadQuery.class).getProperty("added"));
                    assertEquals(2, other.createNamedQuery(name).getResultList().size());
                });
            }
        }));
    }

    @Test
    public void anotherEntityDoesNotChangeTheNamedQuery() {
        withHandlers(handler -> {
            assertEquals(NativeObjectItem.class, handler.createNamedQuery("NativeObjectItem.cached",
                    NativeObjectItem.class).getResultList().get(0).getClass());
            assertRows(handler.createNamedQuery("NativeObjectItem.cached", Object.class));
            assertEquals(Object[].class,
                    handler.createNamedQuery("NativeObjectItem.cached").getResultList().get(0).getClass());

            for (String name : List.of("NativeObjectItem.entity", "NativeObjectItem.cachedEntity")) {
                assertEquals(NativeObjectResults.Summarized.class, handler.createNamedQuery(name,
                        NativeObjectResults.Summarized.class).getResultList().get(0).getClass());
                for (Class<?> type : List.of(Object.class, NativeObjectResults.Base.class)) {
                    assertEquals(NativeObjectItem.class,
                            handler.createNamedQuery(name, type).getResultList().get(0).getClass());
                }
                assertEquals(NativeObjectItem.class, handler.createNamedQuery(name).getResultList().get(0).getClass());
            }
        });
    }

    @Test
    public void registeredQueryHasBoxedType() {
        withHandlers(handler -> {
            for (Class<?> type : List.of(Object.class, Comparable.class)) {
                String name = handler.getClass().getSimpleName() + type.getSimpleName();
                assertEquals(Integer.class,
                        emf.addNamedQuery(name, handler.createNamedQuery("NativeObjectItem.int", type)).getResultType());
                assertEquals(List.of(1, 2), handler.createQuery(emf.getNamedQueries(type).get(name)).getResultList());
            }
        });
    }

    @Test
    public void registeredQueryKeepsObject() {
        withHandlers(handler -> {
            String name = handler.getClass().getSimpleName();
            Map<String, TypedQuery<Object>> queries = Map.of(
                    name + ".ofType", handler.createNativeQuery(COLUMN).ofType(Object.class),
                    name + ".named", handler.createNamedQuery("NativeObjectItem.column", Object.class),
                    name + ".native", handler.createNativeQuery(COLUMN, Object.class));
            queries.forEach((key, query) -> {
                TypedQueryReference<Object> reference = emf.addNamedQuery(key, query);
                assertEquals(Object.class, reference.getResultType());
                assertNames(handler.createQuery(reference));
                assertNames(handler.createQuery(emf.getNamedQueries(Object.class).get(key)));
                assertNames(handler.createNamedQuery(key, Object.class));
                assertEquals("first", handler.createNamedQuery(key, String.class).getResultList().get(0));
            });
            // the query which was created with a type is not changed itself
            assertFalse(emf.getNamedQueries(Object.class).containsKey("NativeObjectItem.column"));
        });
    }

    @Test
    public void resultTypeHint() {
        withHandlers(handler -> {
            Object row = handler.createNativeQuery(COLUMNS).setHint("eclipselink.result-type", "Map")
                    .ofType(Object.class).getResultList().get(0);
            assertTrue(row instanceof Map<?, ?>);
        });
    }

    @Test
    public void nativeQuery() {
        withHandlers(handler -> {
            assertNames(handler.createNativeQuery(COLUMN, Object.class));
            assertRows(handler.createNativeQuery(COLUMNS, Object.class));
        });
    }

    @Test
    public void ofType() {
        withHandlers(handler -> {
            assertNames(handler.createNativeQuery(COLUMN).ofType(Object.class));
            assertRows(handler.createNativeQuery(COLUMNS).ofType(Object.class));
            assertNames(handler.createNamedQuery("NativeObjectItem.column").ofType(Object.class));
        });
    }

    @Test
    public void columnWithNull() {
        emf.runInTransaction(em -> em.persist(new NativeObjectItem(3, null)));
        String sql = "SELECT NAME FROM NATIVE_OBJECT_ITEM WHERE ID = 3";
        withHandlers(handler -> {
            List<Object> result = handler.createNativeQuery(sql, Object.class).getResultList();
            assertEquals(1, result.size());
            assertNull(result.get(0));
        });
    }
}
