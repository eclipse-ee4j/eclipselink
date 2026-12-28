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
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.StoredProcedureQuery;
import jakarta.persistence.Tuple;
import jakarta.persistence.TupleElement;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.TypedQueryReference;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.TupleItem;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/** JPQL and native queries with the result class {@code Tuple}. */
@RunWith(EmfRunner.class)
public class TestTupleResultClass {

    private static final String JPQL = "select i.id as itemId, i.name as name from TupleItem i order by i.id";
    private static final String SQL = "SELECT ID AS ITEMID, NAME FROM TUPLE_ITEM ORDER BY ID";

    @Emf(name = "tuple-result-class", createTables = DDLGen.DROP_CREATE,
            classes = {TupleItem.class, TupleItem.Special.class,
                    TupleItem.Part.class, TupleItem.Note.class, TupleItem.Place.class, TupleItem.Place.Key.class,
                    TupleItem.Part.Size.class, TupleItem.Part.PriceConverter.class, TupleItem.Single.class,
                    TupleItem.Dependent.class, TupleItem.PartDetail.class, TupleItem.Detail.class,
                    TupleItem.Pair.class, TupleItem.Embedded1.class, TupleItem.Embedded1.Key.class,
                    TupleItem.PartLabel.class, TupleItem.PlaceDetail.class})
    private EntityManagerFactory emf;

    @Before
    public void seed() {
        emf.runInTransaction(em -> {
            for (String entity : List.of("Pair", "Dependent", "Single", "PartDetail", "PartLabel", "Detail", "Embedded1",
                    "Note", "Part", "PlaceDetail", "Place", "TupleItem")) {
                em.createStatement("delete from " + entity).execute();
            }
            TupleItem first = new TupleItem(1, "first");
            em.persist(first);
            em.persist(new TupleItem.Note(first, 7));
            var part = new TupleItem.Part("a", 3, "part");
            em.persist(part);
            em.persist(new TupleItem.PartDetail(part));
            em.persist(new TupleItem.PartLabel("a", 3, part));
            em.persist(new TupleItem.Detail(first));
            em.persist(new TupleItem.Pair(part, first));
            var single = new TupleItem.Single(8);
            em.persist(single);
            em.persist(new TupleItem.Dependent(single));
            em.persist(new TupleItem.Embedded1(9));
            var place = new TupleItem.Place(new TupleItem.Place.Key(4, 5));
            em.persist(place);
            em.persist(new TupleItem.PlaceDetail(place));
            em.persist(new TupleItem.Special(2, "second"));
        });
        emf.getCache().evictAll();
    }

    private void withHandlers(Consumer<EntityHandler> assertions) {
        try (EntityManager em = emf.createEntityManager()) {
            assertions.accept(em);
        }
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertions.accept(agent);
        }
    }

    private static List<String> aliases(Tuple tuple) {
        return tuple.getElements().stream().map(element -> (String) element.getAlias()).toList();
    }

    private static List<Class<?>> types(Tuple tuple) {
        return tuple.getElements().stream().<Class<?>>map(TupleElement::getJavaType).toList();
    }

    private static void assertRows(TypedQuery<Tuple> query) {
        List<Tuple> rows = query.getResultList();
        assertEquals(2, rows.size());
        for (int i = 0; i < 2; i++) {
            Tuple row = rows.get(i);
            assertEquals(2, row.toArray().length);
            assertEquals(i + 1, ((Number) row.get("itemId")).intValue());
            assertEquals(row.get("itemId"), row.get(0));
            assertEquals(i == 0 ? "first" : "second", row.get("name"));
            assertEquals(row.get("name"), row.get(1, String.class));
            // the elements are the same for all rows
            assertEquals(row.get("name"), row.get(rows.get(0).getElements().get(1)));
        }
    }

    @Test
    public void jpqlQuery() {
        withHandlers(handler -> {
            assertRows(handler.createQuery(JPQL, Tuple.class));
            Tuple row = handler.createQuery(JPQL, Tuple.class).setMaxResults(1).getSingleResult();
            assertEquals(List.of("itemId", "name"), aliases(row));
            assertEquals(List.of(Integer.class, String.class), types(row));
            assertEquals(Integer.valueOf(1), row.get("itemId", int.class));
            assertThrows(IllegalArgumentException.class, () -> row.get("other"));
            assertThrows(IllegalArgumentException.class, () -> row.get("name", Integer.class));
            assertThrows(IllegalArgumentException.class, () -> row.get(2));
            assertEquals(2, handler.createQuery(JPQL, Tuple.class).getResultStream().count());
        });
    }

    @Test
    public void aliasesDoNotChangeCachedStatement() {
        withHandlers(handler -> {
            assertRows(handler.createQuery(JPQL, Tuple.class));
            assertArrayEquals(new Object[] {1, "first"},
                    handler.createQuery(JPQL, Object[].class).setMaxResults(1).getSingleResult());
            assertEquals(new TupleItem.Row(1, "first"),
                    handler.createQuery(JPQL, TupleItem.Row.class).setMaxResults(1).getSingleResult());
            assertRows(handler.createQuery(JPQL, Tuple.class));
        });
    }

    @Test
    public void itemsWithoutVariableHaveNoAlias() {
        withHandlers(handler -> {
            Tuple row = handler.createQuery("select i.name, upper(i.name), i.name as again from TupleItem i where i.id = 1",
                    Tuple.class).getSingleResult();
            assertEquals(Arrays.asList(null, null, "again"), aliases(row));
            assertThrows(IllegalArgumentException.class, () -> row.get("name"));
            assertThrows(IllegalArgumentException.class, () -> row.get((String) null));
            // equal elements are told apart
            assertEquals("FIRST", row.get(row.getElements().get(1)));
        });
    }

    @Test
    public void singleItem() {
        withHandlers(handler -> {
            Tuple name = handler.createQuery("select i.name as name from TupleItem i where i.id = 1", Tuple.class).getSingleResult();
            assertEquals("first", name.get("name"));
            assertEquals(1, name.getElements().size());
            Tuple count = handler.createQuery("select count(i) as total from TupleItem i", Tuple.class).getSingleResult();
            assertEquals(Long.valueOf(2), count.get("total", Long.class));
            Tuple none = handler.createQuery("select max(i.id) as top from TupleItem i where i.id > 9", Tuple.class).getSingleResult();
            assertNull(none.get("top"));
            assertTrue(handler.createQuery("select i.id as itemId from TupleItem i where i.id > 9", Tuple.class).getResultList().isEmpty());
        });
    }

    @Test
    public void entityItem() {
        withHandlers(handler -> {
            for (String jpql : List.of("select i as item from TupleItem i order by i.id",
                    "select i as item from TupleItem i where i.id = 1",
                    "select i as item, i.name as name from TupleItem i order by i.id")) {
                Tuple row = handler.createQuery(jpql, Tuple.class).getResultList().get(0);
                TupleItem item = row.get("item", TupleItem.class);
                assertEquals(jpql, "first", item.getName());
                assertEquals(TupleItem.class, row.getElements().get(0).getJavaType());
                if (handler instanceof EntityManager em) {
                    assertSame(jpql, em.find(TupleItem.class, 1), item);
                } else {
                    // the entities of an agent are detached, they must not be the ones of the shared cache
                    assertFalse(jpql, item == handler.createQuery(jpql, Tuple.class).getResultList().get(0).get("item"));
                    item.setName("changed");
                    assertEquals(jpql, "first", handler.find(TupleItem.class, 1).getName());
                }
            }
        });
    }

    @Test
    public void functionsAndConstructor() {
        withHandlers(handler -> {
            Tuple row = handler.createQuery("select type(i) as kind, new " + TupleItem.Row.class.getName()
                    + "(i.id, i.name) as dto, :value as bound from TupleItem i where i.id = 2", Tuple.class)
                    .setParameter("value", "bound").getSingleResult();
            assertEquals(List.of("kind", "dto", "bound"), aliases(row));
            assertEquals(TupleItem.Special.class, row.get("kind"));
            assertEquals(Class.class, types(row).get(0));
            assertEquals(new TupleItem.Row(2, "second"), row.get("dto"));
            assertEquals("bound", row.get("bound"));
        });
    }

    @Test
    public void namedQueries() {
        withHandlers(handler -> {
            for (String name : List.of("TupleItem.undeclared", "TupleItem.declared", "TupleItem.cached",
                    "TupleItem.nativeUndeclared", "TupleItem.nativeDeclared", "TupleItem.nativeEntity")) {
                if (name.equals("TupleItem.nativeEntity")) {
                    assertEquals(3, handler.createNamedQuery(name, Tuple.class).getResultList().get(0).getElements().size());
                } else {
                    assertRows(handler.createNamedQuery(name, Tuple.class));
                    assertRows(handler.createNamedQuery(name, Tuple.class));
                    // another type overrides a declared tuple
                    assertEquals("first", ((Object[]) handler.createNamedQuery(name, Object[].class).getResultList().get(0))[1]);
                }
            }
            for (String name : List.of("TupleItem.declared", "TupleItem.nativeDeclared")) {
                assertEquals("first", ((Tuple) handler.createNamedQuery(name).getResultList().get(0)).get("name"));
            }
            assertEquals("first", ((Tuple) handler.createNamedQuery("TupleItem.nativeDeclared", Object.class)
                    .getResultList().get(0)).get("name"));
            assertEquals("first", ((TupleItem) handler.createNamedQuery("TupleItem.nativeEntity").getResultList().get(0)).getName());
        });
        for (String name : List.of("TupleItem.declared", "TupleItem.nativeDeclared")) {
            TypedQueryReference<Tuple> reference = emf.getNamedQueries(Tuple.class).get(name);
            assertEquals(Tuple.class, reference.getResultType());
            withHandlers(handler -> assertRows(handler.createQuery(reference)));
        }
    }

    @Test
    public void nativeQuery() {
        withHandlers(handler -> {
            assertRows(handler.createNativeQuery(SQL, Tuple.class));
            assertRows(handler.createNativeQuery(SQL).ofType(Tuple.class));
            Tuple row = handler.createNativeQuery("SELECT NAME AS LABEL FROM TUPLE_ITEM WHERE ID = ?1", Tuple.class)
                    .setParameter(1, 2).getSingleResult();
            assertEquals("second", row.get("LABEL"));
            assertEquals("second", row.get("label", String.class));
            assertTrue("label".equalsIgnoreCase(row.getElements().get(0).getAlias()));
            assertThrows(IllegalArgumentException.class, () -> row.get("name"));
            assertTrue(handler.createNativeQuery("SELECT ID FROM TUPLE_ITEM WHERE ID > 9", Tuple.class).getResultList().isEmpty());
        });
    }

    @Test
    public void nativeEntityQueryKeepsLabels() {
        for (int i = 0; i < 2; i++) {
            withHandlers(handler -> {
                Tuple row = handler.createNamedQuery("TupleItem.nativeLabels", Tuple.class).getResultList().get(0);
                assertEquals("first", row.get("name"));
                assertEquals("x", row.get("extra", String.class).trim());
                assertEquals("y", row.get("a.key", String.class).trim());
                assertEquals("first", ((TupleItem) handler.createNamedQuery("TupleItem.nativeLabels").getResultList().get(0)).getName());
            });
        }
    }

    @Test
    public void otherResultClassesOfNativeEntityQuery() {
        withHandlers(handler -> {
            Tuple names = handler.createNamedQuery("TupleItem.nativeNames", Tuple.class).getSingleResult();
            assertEquals("first", names.get(1));
            assertEquals("second", names.get(2));
            // these still use the fields of the entity
            assertEquals(new TupleItem.Names(1, "first", "second"),
                    handler.createNamedQuery("TupleItem.nativeNames", TupleItem.Names.class).getSingleResult());
            assertEquals(LocalDate.of(2026, 12, 28),
                    handler.createNamedQuery("Single.native", Object[].class).getSingleResult()[1]);
        });
    }

    @Test
    public void nativeQueryWithRepeatedLabels() {
        withHandlers(handler -> {
            Tuple row = handler.createNativeQuery("SELECT A.NAME, B.NAME FROM TUPLE_ITEM A, TUPLE_ITEM B"
                    + " WHERE A.ID = 1 AND B.ID = 2", Tuple.class).getSingleResult();
            assertArrayEquals(new Object[] {"first", "second"}, row.toArray());
            assertEquals("first", row.get("NAME"));
            assertEquals("second", row.get(row.getElements().get(1)));
        });
    }

    @Test
    public void nativeLabelsWithDot() {
        withHandlers(handler -> {
            Tuple row = handler.createNativeQuery("SELECT ID AS \"a.key\", NAME AS \"b.key\" FROM TUPLE_ITEM WHERE ID = 1",
                    Tuple.class).getSingleResult();
            assertEquals(List.of("a.key", "b.key"), aliases(row));
            assertEquals("first", row.get("b.key"));
            assertThrows(IllegalArgumentException.class, () -> row.get("key"));
        });
    }

    @Test
    public void valuesHaveTheTypesOfTheirElements() {
        withHandlers(handler -> {
            Tuple row = handler.createQuery("select true as flag, 5L as big, 1.5f as single, 1.5 as real, 2bd as exact,"
                    + " current_timestamp as moment, current_date as day, current_time as clock, i.id * 1.5 as product,"
                    + " {d '2026-01-02'} as jdbcDay, {ts '2026-01-02 03:04:05.0'} as jdbcMoment,"
                    + " avg(i.id) as mean, count(i) as total from TupleItem i where i.id = 1 group by i.id", Tuple.class)
                    .getSingleResult();
            for (TupleElement<?> element : row.getElements()) {
                Object value = row.get(element);
                assertTrue(element.getAlias(), element.getJavaType() != Object.class && element.getJavaType().isInstance(value));
                assertEquals(value, row.get((String) element.getAlias(), element.getJavaType()));
            }
            assertEquals(Boolean.TRUE, row.get("flag", Boolean.class));
            assertEquals(Long.valueOf(5), row.get("big", Long.class));
            assertEquals(Date.valueOf("2026-01-02"), row.get("jdbcDay"));

            Tuple note = handler.createQuery("select key(n) as line from TupleItem i join i.notesByLine n", Tuple.class)
                    .getSingleResult();
            assertEquals(7, note.get("line"));
            assertEquals(List.of(Integer.class), types(note));
            // other result classes keep the type int of the attribute
            assertEquals(Integer.valueOf(7), handler.createQuery("select key(n) from TupleItem i join i.notesByLine n", int.class)
                    .getSingleResult());
        });
    }

    @Test
    public void attributesWithConverter() {
        withHandlers(handler -> {
            Tuple row = handler.createQuery("select p.price as price, max(p.price) as top, coalesce(p.price, p.price) as raw,"
                    + " case when p.position = 3 then p.price else p.price end as choice from Part p group by p.price, p.position",
                    Tuple.class).getSingleResult();
            var price = new TupleItem.Part.Price(10);
            // COALESCE and CASE return the column value, as for an array
            assertArrayEquals(new Object[] {price, price, "EUR 10", "EUR 10"}, row.toArray());
        });
    }

    @Test
    public void embeddableAndFetchJoin() {
        withHandlers(handler -> {
            Tuple part = handler.createQuery("select p.size as dimensions, p.name as name from Part p", Tuple.class).getSingleResult();
            assertArrayEquals(new Object[] {new TupleItem.Part.Size(2, 3), "part"}, part.toArray());
            Tuple row = handler.createQuery("select i as item, i.name as name from TupleItem i join fetch i.notes", Tuple.class)
                    .getSingleResult();
            TupleItem item = row.get("item", TupleItem.class);
            assertTrue(emf.getPersistenceUnitUtil().isLoaded(item, "notes"));
            assertEquals(1, item.getNotes().size());
        });
    }

    @Test
    public void compositeKeyIsOneElement() {
        withHandlers(handler -> {
            var partKey = new TupleItem.Part.Key("a", 3);
            Tuple part = handler.createQuery("select id(p) as key1, p.name as name, id(p) from Part p", Tuple.class).getSingleResult();
            assertEquals(Arrays.asList("key1", "name", null), aliases(part));
            assertEquals(List.of(TupleItem.Part.Key.class, String.class, TupleItem.Part.Key.class), types(part));
            assertArrayEquals(new Object[] {partKey, "part", partKey}, part.toArray());
            assertEquals(partKey, handler.createQuery("select id(p) from Part p", Tuple.class).getSingleResult().get(0));

            Tuple note = handler.createQuery("select id(n) as key1, n.line as line from Note n", Tuple.class).getSingleResult();
            assertEquals(new TupleItem.Note.Key(1, 7), note.get("key1"));
            assertEquals(7, note.get(1));

            Tuple place = handler.createQuery("select id(p) as key1 from Place p", Tuple.class).getSingleResult();
            assertEquals(new TupleItem.Place.Key(4, 5), place.get("key1"));
        });
    }

    @Test
    public void keyIsTheIdentifierOfTheEntity() {
        withHandlers(handler -> {
            for (String entity : List.of("Single", "Dependent", "PartDetail", "PartLabel", "Detail", "Embedded1", "Part",
                    "Place", "PlaceDetail", "Note")) {
                Tuple row = handler.createQuery("select id(e) as key1, e as entity from " + entity + " e", Tuple.class).getSingleResult();
                Object key = row.get("key1");
                assertEquals(entity, emf.getPersistenceUnitUtil().getIdentifier(row.get("entity")), key);
                assertEquals(entity, key.getClass(), types(row).get(0));
                Tuple missing = handler.createQuery("select i.name as name, id(e) as key1 from TupleItem i left join " + entity
                        + " e on i.id > 9 where i.id = 1", Tuple.class).getSingleResult();
                assertArrayEquals(entity, new Object[] {"first", null}, missing.toArray());
            }
            Tuple simple = handler.createQuery("select id(i) as key1, id(p) as key2 from TupleItem i"
                    + " left join TupleItem p on p.id > 9 where i.id = 1", Tuple.class).getSingleResult();
            assertArrayEquals(new Object[] {1, null}, simple.toArray());
            assertEquals(List.of(Integer.class, Integer.class), types(simple));
            assertEquals(new TupleItem.Single.Key(8),
                    handler.createQuery("select id(s) from Single s", Tuple.class).getSingleResult().get(0));
        });
    }

    @Test
    public void incompleteKeyIsRefused() {
        withHandlers(handler -> {
            String jpql = "select id(p) from Pair p";
            var failure = assertThrows(IllegalArgumentException.class, () -> handler.createQuery(jpql, Tuple.class));
            assertTrue(failure.getMessage(), failure.getMessage().contains("Pair"));
            // ID only selects the first one of the two entities
            assertEquals(TupleItem.Part.class, handler.createQuery(jpql, TupleItem.Part.class).getSingleResult().getClass());
        });
    }

    @Test
    public void distinctKeepsThePositionOfAMissingKey() {
        withHandlers(handler -> {
            List<Tuple> rows = handler.createQuery("select distinct id(p) as left1, id(q) as right1 from TupleItem i"
                    + " left join Part p on p.position = i.id + 2 left join Part q on q.position = i.id + 1", Tuple.class).getResultList();
            var key = new TupleItem.Part.Key("a", 3);
            assertEquals(2, rows.size());
            assertEquals(Set.of(Arrays.asList(key, null), Arrays.asList(null, key)),
                    Set.of(Arrays.asList(rows.get(0).toArray()), Arrays.asList(rows.get(1).toArray())));
            // equal rows are still one
            assertEquals(1, handler.createQuery("select distinct id(p) as key1 from TupleItem i"
                    + " left join Part p on p.position = 99", Tuple.class).getResultList().size());
        });
    }

    @Test
    public void distinctKeepsKeysOfEntitiesWithEmptyAttributes() {
        emf.runInTransaction(em -> {
            var place = new TupleItem.Place(new TupleItem.Place.Key(4, 6));
            em.persist(place);
            em.persist(new TupleItem.PlaceDetail(place));
        });
        withHandlers(handler -> {
            List<Tuple> rows = handler.createQuery("select distinct id(d) as key1 from PlaceDetail d", Tuple.class).getResultList();
            assertEquals(2, rows.size());
            assertEquals(Set.of(new TupleItem.Place.Key(4, 5), new TupleItem.Place.Key(4, 6)),
                    Set.of(rows.get(0).get("key1"), rows.get(1).get("key1")));
        });
    }

    @Test
    public void lockModeAppliesToEntities() {
        for (Supplier<EntityHandler> handlers : List.<Supplier<EntityHandler>>of(emf::createEntityManager, emf::createEntityAgent)) {
            for (LockModeType mode : List.of(LockModeType.OPTIMISTIC_FORCE_INCREMENT, LockModeType.PESSIMISTIC_FORCE_INCREMENT)) {
                int expected = version() + 1;
                try (EntityHandler handler = handlers.get()) {
                    handler.getTransaction().begin();
                    assertNotNull(lockedPart(handler, mode));
                    handler.getTransaction().commit();
                    if (handler instanceof EntityAgent) {
                        // the entity is selected twice, an agent increments the version for each, also in an array
                        expected++;
                    }
                }
                assertEquals(mode.name(), expected, version());
            }
            try (EntityHandler handler = handlers.get()) {
                handler.getTransaction().begin();
                assertNotNull(lockedPart(handler, LockModeType.OPTIMISTIC));
                emf.runInTransaction(em -> em.createQuery("select p from Part p", TupleItem.Part.class).getSingleResult()
                        .setName(handler.getClass().getSimpleName()));
                assertThrows(PersistenceException.class, () -> handler.getTransaction().commit());
            }
        }
    }

    private static Object lockedPart(EntityHandler handler, LockModeType mode) {
        // an embeddable can't be locked, and an entity can occur twice
        Tuple row = handler.createQuery("select p as part, p.size as dimensions, id(p) as key1, p as again from Part p",
                Tuple.class).setLockMode(mode).getSingleResult();
        assertSame(row.get("part"), row.get("again"));
        assertEquals(new TupleItem.Part.Size(2, 3), row.get("dimensions"));
        return row.get("part");
    }

    private int version() {
        return emf.callInTransaction(em -> em.createQuery("select p.version from Part p", Integer.class).getSingleResult());
    }

    @Test
    public void compositeKeyOfMissingEntityIsNull() {
        withHandlers(handler -> {
            Tuple row = handler.createQuery("select i.name as name, id(p) as key1, p as part from TupleItem i"
                    + " left join Part p on p.position = 99 where i.id = 1", Tuple.class).getSingleResult();
            assertArrayEquals(new Object[] {"first", null, null}, row.toArray());
            assertNull(row.get("key1", TupleItem.Part.Key.class));
        });
    }

    @Test
    public void compositeKeyWithOtherResultClasses() {
        emf.runInTransaction(em -> emf.addNamedQuery("Part.keys",
                em.createQuery("select id(p) as key1, p.name as name from Part p", Tuple.class)));
        withHandlers(handler -> {
            for (int i = 0; i < 2; i++) {
                assertEquals(new TupleItem.Part.Key("a", 3),
                        handler.createNamedQuery("Part.keys", Tuple.class).getSingleResult().get("key1"));
                // an array still has the attributes of the key
                assertEquals(3, handler.createNamedQuery("Part.keys", Object[].class).getSingleResult().length);
            }
        });
    }

    @Test
    public void storedProcedure() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            Connection connection = em.unwrap(Connection.class);
            try {
                // TestEntityAgentQueryProcedures covers H2, a Derby server doesn't know this class
                assumeTrue(connection.getMetaData().getURL().startsWith("jdbc:derby:memory:"));
                try (Statement statement = connection.createStatement()) {
                    statement.execute("CREATE PROCEDURE TUPLE_ROWS() LANGUAGE JAVA PARAMETER STYLE JAVA READS SQL DATA"
                            + " DYNAMIC RESULT SETS 1 EXTERNAL NAME '" + TestTupleResultClass.class.getName() + ".rows'");
                }
                StoredProcedureQuery declared = em.createStoredProcedureQuery("TUPLE_ROWS", Tuple.class);
                assertEquals("second", ((Tuple) declared.getResultList().get(1)).get("name"));
                List<Tuple> rows = em.createStoredProcedureQuery("TUPLE_ROWS").getResultList(Tuple.class);
                assertEquals(List.of("first", "second"), rows.stream().map(row -> row.get("name")).toList());
            } catch (SQLException exception) {
                throw new AssertionError(exception);
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    /** The body of the procedure TUPLE_ROWS. */
    public static void rows(ResultSet[] result) throws SQLException {
        result[0] = DriverManager.getConnection("jdbc:default:connection").createStatement().executeQuery(SQL);
    }

    @Test
    public void tuplesAreSerializable() {
        withHandlers(handler -> {
            for (TypedQuery<Tuple> query : List.of(handler.createQuery(JPQL, Tuple.class), handler.createNativeQuery(SQL, Tuple.class))) {
                Tuple row = copy(query.getResultList().get(1));
                assertEquals("second", row.get("name"));
                assertEquals("second", row.get(row.getElements().get(1)));
            }
        });
    }

    private static Tuple copy(Tuple tuple) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeObject(tuple);
            out.flush();
            try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                return (Tuple) in.readObject();
            }
        } catch (java.io.IOException | ClassNotFoundException exception) {
            throw new AssertionError(exception);
        }
    }
}
