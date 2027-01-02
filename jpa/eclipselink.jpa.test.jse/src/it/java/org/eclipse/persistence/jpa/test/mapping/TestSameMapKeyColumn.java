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
package org.eclipse.persistence.jpa.test.mapping;

import static org.junit.Assert.assertEquals;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.mapping.model.SameMapKeyColumn.Amount;
import org.eclipse.persistence.jpa.test.mapping.model.SameMapKeyColumn.Child;
import org.eclipse.persistence.jpa.test.mapping.model.SameMapKeyColumn.Day;
import org.eclipse.persistence.jpa.test.mapping.model.SameMapKeyColumn.EntityKeys;
import org.eclipse.persistence.jpa.test.mapping.model.SameMapKeyColumn.ForeignKey;
import org.eclipse.persistence.jpa.test.mapping.model.SameMapKeyColumn.JoinAndCollectionTable;
import org.eclipse.persistence.jpa.test.mapping.model.SameMapKeyColumn.OwnColumn;
import org.eclipse.persistence.jpa.test.mapping.model.SameMapKeyColumn.Target;
import org.eclipse.persistence.jpa.test.mapping.model.SameMapKeyColumn.TwoJoinTables;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * The key column of a map belongs to the table of the map, also if another table has a column with the same name.
 * Each case has its own persistence unit, because one wrong mapping stops the whole unit. The units share the table of
 * the targets, so each test uses its own ids.
 */
@RunWith(EmfRunner.class)
public class TestSameMapKeyColumn {

    @Emf(name = "twoJoinTables", createTables = DDLGen.DROP_CREATE, classes = {TwoJoinTables.class, Target.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory twoJoinTables;

    @Emf(name = "joinAndCollectionTable", createTables = DDLGen.DROP_CREATE,
            classes = {JoinAndCollectionTable.class, Target.class, Amount.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory joinAndCollectionTable;

    @Emf(name = "ownColumn", createTables = DDLGen.DROP_CREATE, classes = {OwnColumn.class, Target.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory ownColumn;

    @Emf(name = "entityKeys", createTables = DDLGen.DROP_CREATE,
            classes = {EntityKeys.class, Target.class, Day.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory entityKeys;

    @Emf(name = "foreignKey", createTables = DDLGen.DROP_CREATE, classes = {ForeignKey.class, Child.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory foreignKey;

    @Test
    public void twoJoinTables() {
        inTransaction(twoJoinTables, em -> {
            TwoJoinTables owner = new TwoJoinTables();
            owner.id = 1;
            owner.first.put("monday", target(em, 1));
            owner.second.put("friday", target(em, 2));
            em.persist(owner);
        });
        assertMap(twoJoinTables, TwoJoinTables.class, "first", owner -> owner.first, "{monday=target1}");
        assertMap(twoJoinTables, TwoJoinTables.class, "second", owner -> owner.second, "{friday=target2}");

        // A changed key is written into the table of its own map.
        inTransaction(twoJoinTables, em -> {
            TwoJoinTables owner = em.find(TwoJoinTables.class, 1);
            owner.second.put("sunday", owner.second.remove("friday"));
        });
        assertMap(twoJoinTables, TwoJoinTables.class, "first", owner -> owner.first, "{monday=target1}");
        assertMap(twoJoinTables, TwoJoinTables.class, "second", owner -> owner.second, "{sunday=target2}");
    }

    @Test
    public void joinTableAndCollectionTable() {
        inTransaction(joinAndCollectionTable, em -> {
            JoinAndCollectionTable owner = new JoinAndCollectionTable();
            owner.id = 1;
            owner.first.put("monday", target(em, 3));
            owner.second.put("friday", new Amount(2));
            em.persist(owner);
        });
        assertMap(joinAndCollectionTable, JoinAndCollectionTable.class, "first", owner -> owner.first,
                "{monday=target3}");
        assertMap(joinAndCollectionTable, JoinAndCollectionTable.class, "second", owner -> owner.second,
                "{friday=amount2}");
    }

    @Test
    public void columnOfTheOwner() {
        inTransaction(ownColumn, em -> {
            OwnColumn owner = new OwnColumn();
            owner.id = 1;
            owner.weekday = "friday";
            owner.first.put("monday", target(em, 4));
            em.persist(owner);
        });
        assertMap(ownColumn, OwnColumn.class, "first", owner -> owner.first, "{monday=target4}");
        try (EntityManager em = ownColumn.createEntityManager()) {
            assertEquals("friday", em.find(OwnColumn.class, 1).weekday);
        }
    }

    @Test
    public void entityKeys() {
        inTransaction(entityKeys, em -> {
            EntityKeys owner = new EntityKeys();
            owner.id = 1;
            owner.day = day(em, 1);
            owner.first.put(day(em, 2), target(em, 5));
            owner.second.put(day(em, 3), target(em, 6));
            em.persist(owner);
        });
        assertMap(entityKeys, EntityKeys.class, "first", owner -> owner.first, "{day2=target5}");
        assertMap(entityKeys, EntityKeys.class, "second", owner -> owner.second, "{day3=target6}");
        try (EntityManager em = entityKeys.createEntityManager()) {
            assertEquals("day1", em.find(EntityKeys.class, 1).day.toString());
        }
    }

    @Test
    public void tableOfTheTarget() {
        inTransaction(foreignKey, em -> {
            ForeignKey owner = new ForeignKey();
            owner.id = 1;
            owner.weekday = "friday";
            Child child = new Child();
            child.id = 2;
            child.owner = owner;
            owner.first.put("monday", child);
            em.persist(owner);
            em.persist(child);
        });
        assertMap(foreignKey, ForeignKey.class, "first", owner -> owner.first, "{monday=child2}");
        try (EntityManager em = foreignKey.createEntityManager()) {
            assertEquals("friday", em.find(ForeignKey.class, 1).weekday);
        }
    }

    private static Target target(EntityManager em, int id) {
        // The table is shared, so a row of an earlier run can still be there.
        return em.merge(new Target(id));
    }

    private static Day day(EntityManager em, int id) {
        Day day = new Day(id);
        em.persist(day);
        return day;
    }

    private static void inTransaction(EntityManagerFactory emf, Consumer<EntityManager> work) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            work.accept(em);
            em.getTransaction().commit();
        }
    }

    /** Reads the map through its owner and its keys with a query, both from the database. */
    private static <T> void assertMap(EntityManagerFactory emf, Class<T> type, String name,
            Function<T, Map<?, ?>> map, String expected) {
        try (EntityManager em = emf.createEntityManager()) {
            // The copy reads a lazy map from the database.
            assertEquals(expected, new HashMap<>(map.apply(em.find(type, 1))).toString());
        }
        try (EntityManager em = emf.createEntityManager()) {
            String entity = emf.getMetamodel().entity(type).getName();
            List<Object> keys = em.createQuery(
                    "SELECT KEY(m) FROM " + entity + " o JOIN o." + name + " m", Object.class).getResultList();
            assertEquals(1, keys.size());
            assertEquals(expected.substring(1, expected.indexOf('=')), keys.get(0).toString());
        }
    }
}
