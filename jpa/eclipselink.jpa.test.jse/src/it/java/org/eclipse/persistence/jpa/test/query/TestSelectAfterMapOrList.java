/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.query.model.MapKindsOwner;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * A joined map selects its key and an ordered list its order column too. The items after it have to be read from the
 * right columns.
 */
@RunWith(EmfRunner.class)
public class TestSelectAfterMapOrList {

    private static final String ITEM = "Item item extra";

    @Emf(createTables = DDLGen.DROP_CREATE,
            classes = {MapKindsOwner.class, MapKindsOwner.Place.class, MapKindsOwner.Item.class,
                    MapKindsOwner.SpecialItem.class, MapKindsOwner.Part.class, MapKindsOwner.Code.class,
                    MapKindsOwner.Size.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    public static class Pair {

        private final Object value;
        private final String note;

        public Pair(MapKindsOwner.Item value, String note) {
            this.value = value;
            this.note = note;
        }

        @Override
        public String toString() {
            return value + "/" + note;
        }
    }

    @Before
    public void persist() {
        try (EntityManager em = emf.createEntityManager()) {
            if (em.find(MapKindsOwner.class, 1) != null) {
                return;
            }
            em.getTransaction().begin();
            MapKindsOwner.Place place = new MapKindsOwner.Place();
            place.id = 11;
            place.city = "Brno";
            em.persist(place);
            MapKindsOwner.SpecialItem item = new MapKindsOwner.SpecialItem();
            item.id = 21;
            item.name = "item";
            item.extra = "extra";
            item.place = place;
            em.persist(item);
            MapKindsOwner.Code code = new MapKindsOwner.Code("a", "b");

            MapKindsOwner owner = new MapKindsOwner();
            owner.id = 1;
            owner.note = "note";
            MapKindsOwner.Part part = new MapKindsOwner.Part();
            part.id = 31;
            part.name = "part";
            part.owner = owner;
            owner.basicToEntity.put("key", item);
            owner.entityToEntity.put(place, item);
            owner.embeddableToEntity.put(code, item);
            owner.attributeToEntity.put("item", item);
            owner.attributeToPart.put("part", part);
            owner.basicToBasic.put("key", "value");
            owner.entityToBasic.put(place, "value");
            owner.basicToEmbeddable.put("key", new MapKindsOwner.Size(2, 3));
            owner.embeddableToBasic.put(code, "value");
            owner.orderedEntities.add(item);
            owner.orderedBasics.add("value");
            em.persist(owner);
            em.persist(part);
            em.getTransaction().commit();
        }
    }

    @Test
    public void basicKeyAndEntity() {
        checkMap("basicToEntity", "key", ITEM);
    }

    @Test
    public void entityKeyAndEntity() {
        checkMap("entityToEntity", "Place Brno", ITEM);
    }

    @Test
    public void embeddableKeyAndEntity() {
        checkMap("embeddableToEntity", "Code ab", ITEM);
    }

    @Test
    public void attributeOfEntityAsKey() {
        checkMap("attributeToEntity", "item", ITEM);
    }

    @Test
    public void attributeOfOneToManyEntityAsKey() {
        checkMap("attributeToPart", "part", "Part part");
    }

    @Test
    public void basicKeyAndBasic() {
        checkMap("basicToBasic", "key", "value");
    }

    @Test
    public void entityKeyAndBasic() {
        checkMap("entityToBasic", "Place Brno", "value");
    }

    @Test
    public void basicKeyAndEmbeddable() {
        checkMap("basicToEmbeddable", "key", "Size 2x3");
    }

    @Test
    public void embeddableKeyAndBasic() {
        checkMap("embeddableToBasic", "Code ab", "value");
    }

    @Test
    public void orderedListOfEntities() {
        check("SELECT k, o.note, o.id FROM MapKindsOwner o JOIN o.orderedEntities k", ITEM, "note", 1);
        check("SELECT k, INDEX(k), o.note FROM MapKindsOwner o JOIN o.orderedEntities k", ITEM, 0, "note");
    }

    @Test
    public void orderedListOfBasics() {
        check("SELECT k, o.note, o.id FROM MapKindsOwner o JOIN o.orderedBasics k", "value", "note", 1);
    }

    @Test
    public void severalCollections() {
        check("SELECT KEY(a), b, ENTRY(c), o.note FROM MapKindsOwner o JOIN o.entityToEntity a"
                + " JOIN o.orderedEntities b JOIN o.basicToEmbeddable c", "Place Brno", ITEM, "key=Size 2x3", "note");
    }

    /** A fetch join of the Criteria API selects the attributes of the joined entity after the key or order column. */
    @Test
    public void criteriaFetchOfSelectedValue() {
        for (String attribute : List.of("basicToEntity", "entityToEntity", "orderedEntities")) {
            try (EntityManager em = emf.createEntityManager()) {
                CriteriaBuilder builder = em.getCriteriaBuilder();
                CriteriaQuery<Object[]> query = builder.createQuery(Object[].class);
                Root<MapKindsOwner> owner = query.from(MapKindsOwner.class);
                Join<MapKindsOwner, MapKindsOwner.Item> item = owner.join(attribute);
                item.fetch("place");
                query.select(builder.array(item, owner.get("note"), owner.get("id")));
                List<Object[]> rows = em.createQuery(query).getResultList();
                assertEquals(attribute, 1, rows.size());
                assertEquals(attribute, texts(new Object[]{ITEM, "note", 1}), texts(rows.get(0)));
            }
        }
    }

    @Test
    public void constructorExpression() {
        String pair = "SELECT NEW " + Pair.class.getName() + "(k, o.note), o.id FROM MapKindsOwner o JOIN o.";
        check(pair + "basicToEntity k", ITEM + "/note", 1);
        check(pair + "orderedEntities k", ITEM + "/note", 1);
    }

    @Test
    public void distinct() {
        check("SELECT DISTINCT KEY(k), o.note, VALUE(k), o.id FROM MapKindsOwner o JOIN o.entityToEntity k",
                "Place Brno", "note", ITEM, 1);
    }

    /** Entries with the same entity as value and different keys are different. */
    @Test
    public void distinctEntries() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            MapKindsOwner.Place place = new MapKindsOwner.Place();
            place.id = 12;
            place.city = "Praha";
            em.persist(place);
            MapKindsOwner.Item item = em.find(MapKindsOwner.Item.class, 21);
            // One owner has the same entries as the first one, the other one has the same values with other keys
            MapKindsOwner other = new MapKindsOwner();
            other.id = 2;
            other.basicToEntity.put("key", item);
            other.entityToEntity.put(em.find(MapKindsOwner.Place.class, 11), item);
            other.embeddableToEntity.put(new MapKindsOwner.Code("a", "b"), item);
            em.persist(other);
            MapKindsOwner third = new MapKindsOwner();
            third.id = 3;
            third.basicToEntity.put("other", item);
            third.entityToEntity.put(place, item);
            third.embeddableToEntity.put(new MapKindsOwner.Code("c", "d"), item);
            em.persist(third);
            em.flush();

            checkDistinctEntries(em, "basicToEntity", "key", "other");
            checkDistinctEntries(em, "entityToEntity", "Place Brno", "Place Praha");
            checkDistinctEntries(em, "embeddableToEntity", "Code ab", "Code cd");
        } finally {
            em.getTransaction().rollback();
            em.close();
        }
    }

    private static void checkDistinctEntries(EntityManager em, String map, String... keys) {
        List<String> expected = Arrays.stream(keys).map(key -> key + "=" + ITEM).toList();
        String query = "SELECT DISTINCT ENTRY(k) FROM MapKindsOwner o JOIN o." + map + " k";
        assertEquals(query, expected, em.createQuery(query).getResultList().stream().map(TestSelectAfterMapOrList::text).sorted().toList());
    }

    /** The value can be a subclass with its own table, also if the entry is the only item. */
    @Test
    public void entryOnly() {
        try (EntityManager em = emf.createEntityManager()) {
            List<?> entries = em.createQuery("SELECT ENTRY(k) FROM MapKindsOwner o JOIN o.basicToEntity k").getResultList();
            assertEquals(1, entries.size());
            assertEquals("key=" + ITEM, text(entries.get(0)));
        }
    }

    private void checkMap(String map, String key, String value) {
        String entry = key + "=" + value;
        String from = ", o.note, o.id, o FROM MapKindsOwner o JOIN o." + map + " k";
        checkOwner("SELECT KEY(k)" + from, key);
        checkOwner("SELECT VALUE(k)" + from, value);
        checkOwner("SELECT ENTRY(k)" + from, entry);
        checkOwner("SELECT k" + from, value);
        checkOwner("SELECT KEY(k), VALUE(k)" + from, key, value);
        checkOwner("SELECT VALUE(k), KEY(k)" + from, value, key);
        checkOwner("SELECT ENTRY(k), KEY(k)" + from, entry, key);
    }

    private void checkOwner(String query, Object... selected) {
        Object[] expected = new Object[selected.length + 3];
        System.arraycopy(selected, 0, expected, 0, selected.length);
        expected[selected.length] = "note";
        expected[selected.length + 1] = 1;
        expected[selected.length + 2] = "Owner 1";
        check(query, expected);
    }

    private Object[] check(String query, Object... expected) {
        try (EntityManager em = emf.createEntityManager()) {
            List<?> rows = em.createQuery(query).getResultList();
            assertEquals(query, 1, rows.size());
            Object[] row = (Object[]) rows.get(0);
            assertEquals(query, texts(expected), texts(row));
            return row;
        }
    }

    private static List<String> texts(Object[] values) {
        return Arrays.stream(values).map(TestSelectAfterMapOrList::text).toList();
    }

    private static String text(Object value) {
        if (value instanceof Map.Entry<?, ?> entry) {
            return entry.getKey() + "=" + entry.getValue();
        }
        return value instanceof MapKindsOwner owner ? "Owner " + owner.id : String.valueOf(value);
    }
}
