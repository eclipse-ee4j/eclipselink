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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.LockModeType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.NamedAttributeNode;
import jakarta.persistence.NamedEntityGraph;
import jakarta.persistence.NamedSubgraph;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.Query;
import jakarta.persistence.Subgraph;
import jakarta.persistence.Table;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.internal.databaseaccess.Platform;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assume.assumeTrue;

/**
 * Attributes of a subclass subgraph are read from the database. An attribute that counts as loaded without
 * having been read is null, and a merge of the detached entity writes that null to the database.
 */
@RunWith(EmfRunner.class)
public class TestSubclassSubgraph {
    private static final String FETCH_GRAPH = "jakarta.persistence.fetchgraph";
    private static final String RETRIEVE_MODE = "jakarta.persistence.cache.retrieveMode";
    private static final String STORE_MODE = "jakarta.persistence.cache.storeMode";
    private static final String BOX = "select b from SubgraphBox b";
    private static final String NATIVE_VEHICLES = "select v.ID, v.DTYPE, v.NAME, t.LOAD_NAME, k.FLUID, b.SEATS, b.TOUR"
            + " from SUBGRAPH_VEHICLE v left join SUBGRAPH_TRUCK t on t.ID = v.ID left join SUBGRAPH_TANKER k on k.ID = v.ID"
            + " left join SUBGRAPH_BUS b on b.ID = v.ID order by v.ID";

    @Emf(name = "subclass-subgraph", createTables = DDLGen.DROP_CREATE,
            classes = {SubgraphFruit.class, SubgraphApple.class, SubgraphGala.class, SubgraphPear.class, SubgraphVehicle.class,
                    SubgraphTruck.class, SubgraphTanker.class, SubgraphBus.class, SubgraphCoach.class, SubgraphOwner.class,
                    SubgraphShape.class, SubgraphCircle.class, SubgraphSquare.class, SubgraphSize.class,
                    SubgraphInner.class, SubgraphLabel.class, SubgraphBox.class, SubgraphShelf.class,
                    SubgraphRoom.class, SubgraphSafe.class, SubgraphDoor.class, SubgraphSecret.class},
            properties = {@Property(name = "jakarta.persistence.validation.mode", value = "NONE"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @Emf(name = "subclass-subgraph-cache", createTables = DDLGen.DROP_CREATE,
            classes = {SubgraphFruit.class, SubgraphApple.class, SubgraphGala.class, SubgraphPear.class, SubgraphVehicle.class,
                    SubgraphTruck.class, SubgraphTanker.class, SubgraphBus.class, SubgraphCoach.class, SubgraphOwner.class,
                    SubgraphShape.class, SubgraphCircle.class, SubgraphSquare.class, SubgraphSize.class,
                    SubgraphInner.class, SubgraphLabel.class, SubgraphBox.class, SubgraphShelf.class,
                    SubgraphRoom.class, SubgraphSafe.class, SubgraphDoor.class, SubgraphSecret.class},
            properties = {@Property(name = "jakarta.persistence.validation.mode", value = "NONE"),
                    @Property(name = "eclipselink.cache.shared.default", value = "true")})
    private EntityManagerFactory cacheEmf;

    /** The first use of a factory replaces the tables, so both have to be ready before a test writes its data. */
    @Before
    public void createTables() {
        clearCache(emf);
        clearCache(cacheEmf);
    }

    /** Both factories use the same database. */
    private static void seed(EntityManagerFactory factory) {
        factory.runInTransaction(manager -> {
            manager.createQuery("update SubgraphOwner o set o.fruit = null, o.vehicle = null").executeUpdate();
            manager.createNativeQuery("delete from SUBGRAPH_PEAR_TAG").executeUpdate();
            manager.createNativeQuery("delete from SUBGRAPH_PEAR_SEED").executeUpdate();
            for (String type : List.of("SubgraphShelf", "SubgraphBox", "SubgraphRoom", "SubgraphSecret", "SubgraphFruit", "SubgraphVehicle",
                    "SubgraphOwner", "SubgraphShape", "SubgraphCircle", "SubgraphSquare")) {
                manager.createQuery("delete from " + type).executeUpdate();
            }
        });
        factory.runInTransaction(manager -> {
            SubgraphGala gala = new SubgraphGala(3);
            SubgraphTanker tanker = new SubgraphTanker(3);
            SubgraphOwner owner = new SubgraphOwner(1, gala, tanker);
            gala.setOwner(owner);
            SubgraphSecret secret = new SubgraphSecret(1);
            SubgraphBox box = new SubgraphBox(1);
            Stream.of(new SubgraphFruit(1), new SubgraphApple(2), gala, new SubgraphPear(4),
                    new SubgraphVehicle(1), new SubgraphTruck(2), tanker, new SubgraphBus(4),
                    new SubgraphCoach(5), owner, new SubgraphCircle(1), new SubgraphSquare(2),
                    box, new SubgraphShelf(1, box), secret, new SubgraphSafe(1, secret)).forEach(manager::persist);
        });
        clearCache(factory);
    }

    /** Removes the entities. Cache.evictAll() would keep them as invalid ones, and a query reads into them. */
    private static void clearCache(EntityManagerFactory factory) {
        factory.unwrap(JpaEntityManagerFactory.class).getDatabaseSession().getIdentityMapAccessor().initializeIdentityMaps();
    }

    @Test
    public void singleTableQueryOnParent() {
        assertRead(manager -> query(manager, "select f from SubgraphFruit f order by f.id", "Fruit.sort"),
                "SubgraphFruit[name]", "SubgraphApple[name, sort]", "SubgraphGala[name, sort, region]", "SubgraphPear[name]");
    }

    @Test
    public void singleTableQueryOnSubclass() {
        assertRead(manager -> query(manager, "select a from SubgraphApple a order by a.id", "Fruit.sort"),
                "SubgraphApple[name, sort]", "SubgraphGala[name, sort, region]");
    }

    @Test
    public void singleTableFind() {
        assertRead(manager -> List.of(find(manager, "Fruit.sort", 2), find(manager, "Fruit.sort", 3)),
                "SubgraphApple[name, sort]", "SubgraphGala[name, sort, region]");
    }

    @Test
    public void treatedSubgraph() {
        assertRead(manager -> {
            EntityGraph<SubgraphFruit> graph = manager.createEntityGraph(SubgraphFruit.class);
            graph.addAttributeNodes("name");
            graph.addTreatedSubgraph(SubgraphGala.class).addAttributeNodes("region");
            return manager.createQuery("select f from SubgraphFruit f order by f.id", SubgraphFruit.class)
                    .setHint(FETCH_GRAPH, graph).getResultList();
        }, "SubgraphFruit[name]", "SubgraphApple[name]", "SubgraphGala[name, region]", "SubgraphPear[name]");
    }

    /** The class of the query has no subclasses and gets the subgraph of its parent. */
    @Test
    public void joinedQueryOnLeaf() {
        assertRead(manager -> query(manager, "select t from SubgraphTanker t", "Vehicle.load"),
                "SubgraphTanker[name, load]");
    }

    /** One query for each class. */
    @Test
    public void joinedQuery() {
        assertRead(manager -> query(manager, "select v from SubgraphVehicle v where v.id > 1 and v.id < 3", "Vehicle.load"),
                "SubgraphTruck[name, load]");
    }

    /** The query for the parent also reads the class that shares its table. */
    @Test
    public void joinedQueryWithSharedTable() {
        assertRead(manager -> query(manager, "select v from SubgraphVehicle v where v.id > 4", "Vehicle.load"),
                "SubgraphCoach[name, seats, tour]");
    }

    /** ORDER BY reads all classes with one outer join. */
    @Test
    public void joinedQueryWithOuterJoin() {
        assertRead(manager -> query(manager, "select v from SubgraphVehicle v order by v.id", "Vehicle.load"),
                "SubgraphVehicle[name]", "SubgraphTruck[name, load]", "SubgraphTanker[name, load]", "SubgraphBus[name, seats]",
                "SubgraphCoach[name, seats, tour]");
    }

    @Test
    public void joinFetchedRelationship() {
        assertRead(manager -> query(manager, "select o from SubgraphOwner o join fetch o.fruit", "Owner.fruit").stream()
                .map(owner -> ((SubgraphOwner) owner).getFruit()).toList(), "SubgraphGala[name, sort]");
    }

    /** The join reads the tables of all classes. */
    @Test
    public void joinFetchedRelationshipToJoined() {
        assertRead(manager -> query(manager, "select o from SubgraphOwner o join fetch o.vehicle", "Owner.vehicle").stream()
                .map(owner -> ((SubgraphOwner) owner).getVehicle()).toList(), "SubgraphTanker[name, load]");
    }

    /** A native query reads all classes with one statement. */
    @Test
    public void joinedNativeQuery() {
        assertRead(manager -> manager.createNativeQuery(NATIVE_VEHICLES, SubgraphVehicle.class)
                        .setHint(FETCH_GRAPH, manager.getEntityGraph("Vehicle.load")).getResultList(),
                "SubgraphVehicle[name]", "SubgraphTruck[name, load]", "SubgraphTanker[name, load]", "SubgraphBus[name, seats]",
                "SubgraphCoach[name, seats, tour]");
    }

    /** The graph must not change the descriptors, which later operations use too. The classes are read in any order. */
    @Test
    public void tablePerClass() {
        assertRead(manager -> query(manager, "select s from SubgraphShape s", "Shape.radius").stream()
                        .sorted(Comparator.comparing(shape -> ((SubgraphShape) shape).getId())).toList(),
                "SubgraphCircle[name, radius]", "SubgraphSquare[name]");
        try (EntityManager manager = emf.createEntityManager()) {
            assertEquals("side", manager.find(SubgraphSquare.class, 2).value("side"));
            assertEquals(2, manager.createQuery("select s from SubgraphShape s").getResultList().size());
        }
    }

    /** The shared cache has the complete entities before the query. */
    @Test
    public void completeEntitiesInCache() {
        for (boolean valid : List.of(true, false)) {
            assertRead(manager -> {
                manager.createQuery("select f from SubgraphFruit f").getResultList();
                manager.clear();
                if (!valid) {
                    manager.unwrap(JpaEntityManager.class).getServerSession().getIdentityMapAccessor().invalidateAll();
                }
                return query(manager, "select f from SubgraphFruit f order by f.id", "Fruit.sort");
            }, "SubgraphFruit[name]", "SubgraphApple[name, sort]", "SubgraphGala[name, sort, region]", "SubgraphPear[name]");
        }
    }

    /** The rest of the embeddable is loaded too or doesn't count as loaded. */
    @Test
    public void partOfEmbeddable() {
        forPartialSize(TestSubclassSubgraph::mergeRenamed, "renamed", "width", "height", "depth");
    }

    /** These entities are not managed and have no fetch group. */
    @Test
    public void partOfUnmanagedEmbeddable() {
        for (Map<String, Object> hints : List.<Map<String, Object>>of(Map.of("eclipselink.maintain-cache", "false"),
                Map.of("eclipselink.read-only", "true", STORE_MODE, CacheStoreMode.BYPASS))) {
            forPartialSize(hints, TestSubclassSubgraph::mergeRenamed, "renamed", "width", "height", "depth");
            forPartialSize(hints, (factory, manager, pear) -> {
                assertEquals("height", pear.getSize().getHeight());
                assertEquals("depth", pear.getSize().getInner().getDepth());
            }, "name", "width", "height", "depth");
        }
    }

    /** The entity itself has no fetch group then, it couldn't read the rest of the embeddable later. */
    @Test
    public void partOfEmbeddableInCompleteEntity() {
        for (EntityManagerFactory factory : List.of(emf, cacheEmf)) {
            seed(factory);
            try (EntityManager manager = factory.createEntityManager()) {
                EntityGraph<SubgraphFruit> graph = manager.createEntityGraph(SubgraphFruit.class);
                graph.addAttributeNodes("name", "note");
                Subgraph<SubgraphPear> pear = graph.addTreatedSubgraph(SubgraphPear.class);
                pear.addAttributeNodes("shape", "tags", "seeds", "label");
                pear.addSubgraph("size").addAttributeNodes("width");
                SubgraphPear read = (SubgraphPear) manager.createQuery("select f from SubgraphFruit f where f.id = 4")
                        .setHint(FETCH_GRAPH, graph).getSingleResult();
                assertSame(read, manager.createQuery("select f from SubgraphFruit f where f.id = 4").getSingleResult());
                assertEquals("height", read.getSize().getHeight());
                assertEquals("depth", read.getSize().getInner().getDepth());
            }
        }
    }

    /** A copy of an entity with a protected cache takes the values from the cached entity, not from the row. */
    @Test
    public void partOfEmbeddableInProtectedCache() {
        seed(cacheEmf);
        readBox(BOX, List.of(), "height", Map.of());
        SubgraphBox box = readBox(BOX + " where b.id = 1", List.of("name"), "width", Map.of(STORE_MODE, CacheStoreMode.BYPASS,
                "eclipselink.read-only", true));
        clearCache(cacheEmf);
        assertRenamed(box);
    }

    /** The change must not get lost when the merge finds an entity in the cache that was read with the same graph. */
    @Test
    public void mergeIntoPartOfEmbeddableInProtectedCache() {
        seed(cacheEmf);
        readBox(BOX, List.of("name"), "width", Map.of());
        assertRenamed(readBox(BOX, List.of("name"), "width", Map.of(STORE_MODE, CacheStoreMode.BYPASS)));
    }

    /** The entity has no fetch group after a refresh, so its embeddable has to be complete. */
    @Test
    public void mergeNestedEmbeddableAfterProtectedRefresh() {
        updateWidth(false, Map.of(STORE_MODE, CacheStoreMode.REFRESH));
    }

    /** The first query puts the entity into the cache, and the merge finds it there. */
    @Test
    public void mergeNestedEmbeddableAfterProtectedBypass() {
        updateWidth(true, Map.of(STORE_MODE, CacheStoreMode.BYPASS, RETRIEVE_MODE, CacheRetrieveMode.BYPASS));
    }

    private void updateWidth(boolean warm, Map<String, Object> hints) {
        seed(cacheEmf);
        if (warm) {
            readBox(BOX, List.of("name"), "width", Map.of());
        }
        SubgraphBox box = readBox(BOX, List.of("name"), "width", hints);
        box.size.setWidth("changed");
        cacheEmf.runInTransaction(manager -> manager.merge(box));
        try (EntityManager manager = cacheEmf.createEntityManager()) {
            Object[] row = manager.createQuery("select b.name, b.note, b.size.width, b.size.height, b.size.inner.length, "
                    + "b.size.inner.depth from SubgraphBox b", Object[].class).getSingleResult();
            assertArrayEquals(new Object[] {"name", "note", "changed", "height", "length", "depth"}, row);
        }
    }

    private void assertRenamed(SubgraphBox detached) {
        detached.name = "renamed";
        cacheEmf.runInTransaction(manager -> manager.merge(detached));
        clearCache(emf);
        try (EntityManager manager = emf.createEntityManager()) {
            SubgraphBox saved = manager.find(SubgraphBox.class, 1);
            assertEquals(List.of("renamed", "width", "height"),
                    List.of(saved.name, saved.size.getWidth(), saved.size.getHeight()));
        }
    }

    private SubgraphBox readBox(String jpql, List<String> attributes, String sizeAttribute, Map<String, Object> hints) {
        try (EntityManager manager = cacheEmf.createEntityManager()) {
            EntityGraph<SubgraphBox> graph = manager.createEntityGraph(SubgraphBox.class);
            attributes.forEach(graph::addAttributeNodes);
            graph.addSubgraph("size").addAttributeNodes(sizeAttribute);
            Query query = manager.createQuery(jpql).setHint(FETCH_GRAPH, graph);
            hints.forEach(query::setHint);
            return (SubgraphBox) query.getSingleResult();
        }
    }

    /** The shared cache can't have the relationship, it is read for the entity manager only. */
    @Test
    public void partOfEmbeddableWithIsolatedRelationship() {
        seed(cacheEmf);
        try (EntityManager manager = cacheEmf.createEntityManager()) {
            EntityGraph<SubgraphRoom> graph = manager.createEntityGraph(SubgraphRoom.class);
            graph.addAttributeNodes("name");
            graph.addTreatedSubgraph(SubgraphSafe.class).addSubgraph("door").addAttributeNodes("color");
            SubgraphSafe safe = (SubgraphSafe) manager.createQuery("select r from SubgraphRoom r")
                    .setHint(FETCH_GRAPH, graph).getSingleResult();
            assertEquals(List.of("color", "handle", 1), List.of(safe.door.color, safe.door.handle, safe.door.secret.id));
        }
    }

    /** The copy for a read-only query must not get its relationships from the shared cache. */
    @Test
    public void readOnlyPartOfEmbeddableWithIsolatedRelationship() {
        seed(cacheEmf);
        try (EntityManager manager = cacheEmf.createEntityManager()) {
            EntityGraph<SubgraphSafe> graph = manager.createEntityGraph(SubgraphSafe.class);
            graph.addAttributeNodes("name");
            graph.addSubgraph("door").addAttributeNodes("secret", "lazySecret");
            SubgraphSafe safe = (SubgraphSafe) manager.createQuery("select s from SubgraphSafe s")
                    .setHint(FETCH_GRAPH, graph).setHint("eclipselink.read-only", true).getSingleResult();
            assertEquals(List.of("color", "handle", 1, 1),
                    List.of(safe.door.color, safe.door.handle, safe.door.secret.id, safe.door.lazySecret.id));
        }
    }

    /** The class that declares the embeddable doesn't have the protected cache. */
    @Test
    public void mergePartOfEmbeddableWithProtectedCacheInSubclass() {
        for (Map<String, Object> hints : List.<Map<String, Object>>of(Map.of(STORE_MODE, CacheStoreMode.REFRESH),
                Map.of(STORE_MODE, CacheStoreMode.BYPASS), Map.of(STORE_MODE, CacheStoreMode.BYPASS, RETRIEVE_MODE, CacheRetrieveMode.BYPASS))) {
            seed(cacheEmf);
            readRoom("height", Map.of());
            SubgraphRoom room = readRoom("width", hints);
            room.size.setWidth("changed");
            cacheEmf.runInTransaction(manager -> manager.merge(room));
            clearCache(emf);
            try (EntityManager manager = emf.createEntityManager()) {
                SubgraphSize saved = manager.find(SubgraphRoom.class, 1).size;
                assertEquals(hints.toString(), List.of("changed", "height", "length", "depth"),
                        List.of(saved.getWidth(), saved.getHeight(), saved.inner.length, saved.inner.depth));
            }
        }
    }

    /** The shared parent can cache a partial nested query before the protected subclass is read. */
    @Test
    public void mergeProtectedSubclassAfterSharedParent() {
        mergeRoomFromWarmCache("desc");
    }

    @Test
    public void mergeProtectedSubclassBeforeSharedParent() {
        mergeRoomFromWarmCache("asc");
    }

    private void mergeRoomFromWarmCache(String order) {
        seed(cacheEmf);
        cacheEmf.runInTransaction(manager -> manager.persist(new SubgraphRoom(2)));
        clearCache(cacheEmf);
        readRooms(order);
        SubgraphRoom safe = readRooms(order).stream().filter(SubgraphSafe.class::isInstance).findFirst().orElseThrow();
        safe.name = "renamed";
        cacheEmf.runInTransaction(manager -> manager.merge(safe));
        try (EntityManager manager = emf.createEntityManager()) {
            Object[] row = manager.createQuery("select r.name, r.size.width, r.size.height, r.size.inner.length, "
                    + "r.size.inner.depth from SubgraphRoom r where r.id = 1", Object[].class).getSingleResult();
            assertArrayEquals(new Object[] {"renamed", "width", "height", "length", "depth"}, row);
        }
    }

    private List<SubgraphRoom> readRooms(String order) {
        try (EntityManager manager = cacheEmf.createEntityManager()) {
            EntityGraph<SubgraphRoom> graph = manager.createEntityGraph(SubgraphRoom.class);
            graph.addAttributeNodes("name");
            graph.addSubgraph("size").addSubgraph("inner").addAttributeNodes("length");
            return manager.createQuery("select r from SubgraphRoom r order by r.id " + order, SubgraphRoom.class)
                    .setHint(FETCH_GRAPH, graph).getResultList();
        }
    }

    private SubgraphRoom readRoom(String sizeAttribute, Map<String, Object> hints) {
        try (EntityManager manager = cacheEmf.createEntityManager()) {
            EntityGraph<SubgraphRoom> graph = manager.createEntityGraph(SubgraphRoom.class);
            graph.addAttributeNodes("name");
            graph.addSubgraph("size").addAttributeNodes(sizeAttribute);
            Query query = manager.createQuery("select r from SubgraphRoom r").setHint(FETCH_GRAPH, graph);
            hints.forEach(query::setHint);
            return (SubgraphRoom) query.getSingleResult();
        }
    }

    /** Every embeddable needs its own nested query. */
    @Test
    public void partsOfTwoEmbeddablesWithJoinFetch() {
        for (boolean maintainCache : new boolean[] {true, false}) {
            seed(cacheEmf);
            try (EntityManager manager = cacheEmf.createEntityManager()) {
                EntityGraph<SubgraphShelf> graph = manager.createEntityGraph(SubgraphShelf.class);
                Subgraph<Object> box = graph.addSubgraph("box");
                box.addSubgraph("size").addAttributeNodes("width");
                box.addSubgraph("lid").addAttributeNodes("length");
                SubgraphBox read = ((SubgraphShelf) manager.createQuery("select s from SubgraphShelf s join fetch s.box")
                        .setHint(FETCH_GRAPH, graph).setHint("eclipselink.maintain-cache", maintainCache).getSingleResult()).getBox();
                assertEquals(List.of("width", "height", "lid length", "lid depth"),
                        List.of(read.size.getWidth(), read.size.getHeight(), read.lid.length, read.lid.getDepth()));
            }
        }
    }

    /** Reading the rest must not replace the change. */
    @Test
    public void changeManagedPartOfEmbeddableInProtectedCache() {
        seed(cacheEmf);
        cacheEmf.runInTransaction(manager -> {
            EntityGraph<SubgraphBox> graph = manager.createEntityGraph(SubgraphBox.class);
            graph.addAttributeNodes("name");
            graph.addSubgraph("size").addSubgraph("inner").addAttributeNodes("length");
            SubgraphBox box = (SubgraphBox) manager.createQuery(BOX).setHint(FETCH_GRAPH, graph).getSingleResult();
            box.name = "renamed";
            assertEquals("depth", box.size.inner.getDepth());
            assertEquals("renamed", box.name);
        });
    }

    /** A record has no fetch group. */
    @Test
    public void refreshAfterRecordInSubgraph() {
        seed(cacheEmf);
        try (EntityManager manager = cacheEmf.createEntityManager()) {
            EntityGraph<SubgraphFruit> graph = manager.createEntityGraph(SubgraphFruit.class);
            graph.addAttributeNodes("name");
            graph.addTreatedSubgraph(SubgraphPear.class).addAttributeNodes("label");
            EntityGraph<SubgraphFruit> other = manager.createEntityGraph(SubgraphFruit.class);
            other.addAttributeNodes("note");
            String fruit = "select f from SubgraphFruit f where f.id = 4";
            SubgraphPear pear = (SubgraphPear) manager.createQuery(fruit).setHint(FETCH_GRAPH, graph).getSingleResult();
            assertEquals(new SubgraphLabel("text", "color"), pear.getLabel());
            assertSame(pear, manager.createQuery(fruit).setHint(FETCH_GRAPH, other).setHint("eclipselink.refresh", true)
                    .getSingleResult());
            assertEquals(new SubgraphLabel("text", "color"), pear.getLabel());
        }
    }

    private static void mergeRenamed(EntityManagerFactory factory, EntityManager manager, SubgraphPear pear) {
        manager.clear();
        manager.getTransaction().commit();
        pear.rename("renamed");
        factory.runInTransaction(other -> other.merge(pear));
    }

    /** An attribute that isn't in the graph can be used without losing changes of the managed entity. */
    @Test
    public void partOfManagedEmbeddable() {
        forPartialSize((factory, manager, pear) -> {
            assertEquals("height", pear.getSize().getHeight());
            assertEquals("depth", pear.getSize().getInner().getDepth());
        }, "name", "width", "height", "depth");
        forPartialSize((factory, manager, pear) -> pear.getSize().setHeight("new"), "name", "width", "new", "depth");
        forPartialSize((factory, manager, pear) -> {
            pear.rename("renamed");
            assertEquals("height", pear.getSize().getHeight());
        }, "renamed", "width", "height", "depth");
        forPartialSize((factory, manager, pear) -> {
            pear.getSize().setWidth("new");
            assertEquals("height", pear.getSize().getHeight());
        }, "name", "new", "height", "depth");
    }

    private interface PearAction {
        void run(EntityManagerFactory factory, EntityManager manager, SubgraphPear pear);
    }

    /**
     * Reads a pear with a part of its size: with and without the shared cache, bypassing it, and after a write.
     */
    private void forPartialSize(PearAction action, String... expected) {
        forPartialSize(Map.of(), action, expected);
        for (CacheStoreMode mode : CacheStoreMode.values()) {
            forPartialSize(Map.of(STORE_MODE, mode), action, expected);
        }
    }

    /** With a graph for the own class of the pear and one for the parent. */
    private void forPartialSize(Map<String, Object> hints, PearAction action, String... expected) {
        for (EntityManagerFactory factory : List.of(emf, cacheEmf)) {
            for (Class<? extends SubgraphFruit> type : List.of(SubgraphPear.class, SubgraphFruit.class)) {
                seed(factory);
                try (EntityManager manager = factory.createEntityManager()) {
                    manager.getTransaction().begin();
                    try {
                        if (hints.isEmpty()) {
                            manager.createQuery("update SubgraphOwner o set o.fruit = null").executeUpdate();
                        }
                        Query query = manager.createQuery("select f from " + type.getSimpleName() + " f where f.id = 4")
                                .setHint(FETCH_GRAPH, partialSize(manager, type));
                        hints.forEach(query::setHint);
                        action.run(factory, manager, (SubgraphPear) query.getSingleResult());
                        if (manager.getTransaction().isActive()) {
                            manager.getTransaction().commit();
                        }
                    } finally {
                        if (manager.getTransaction().isActive()) {
                            manager.getTransaction().rollback();
                        }
                    }
                }
                factory.getCache().evictAll();
                try (EntityManager manager = factory.createEntityManager()) {
                    SubgraphPear saved = manager.find(SubgraphPear.class, 4);
                    SubgraphSize size = saved.getSize();
                    assertEquals(hints + " " + type.getSimpleName(), List.of(expected),
                            List.of(saved.value("name"), size.getWidth(), size.getHeight(), size.getInner().getDepth()));
                }
            }
        }
    }

    private static EntityGraph<?> partialSize(EntityManager manager, Class<? extends SubgraphFruit> type) {
        EntityGraph<SubgraphPear> own = manager.createEntityGraph(SubgraphPear.class);
        EntityGraph<SubgraphFruit> parent = manager.createEntityGraph(SubgraphFruit.class);
        EntityGraph<?> graph = type == SubgraphPear.class ? own : parent;
        graph.addAttributeNodes("name");
        Subgraph<Object> size = (type == SubgraphPear.class ? own : parent.addTreatedSubgraph(SubgraphPear.class)).addSubgraph("size");
        size.addAttributeNodes("width");
        size.addSubgraph("inner").addAttributeNodes("length");
        return graph;
    }

    /** The entities of an agent are detached and complete, also those of a class without a subgraph. */
    @Test
    public void entityAgent() {
        seed(emf);
        try (EntityManager manager = emf.createEntityManager(); EntityAgent agent = emf.createEntityAgent()) {
            List<SubgraphFruit> fruits = agent.createQuery("select f from SubgraphFruit f order by f.id", SubgraphFruit.class)
                    .setHint(FETCH_GRAPH, manager.getEntityGraph("Fruit.sort")).getResultList();
            assertEquals(4, fruits.size());
            fruits.forEach(TestSubclassSubgraph::assertValues);
            assertEquals(1, agent.fetch(((SubgraphGala) fruits.get(2)).getOwner()).getId());
        }
    }

    @Test
    public void entityAgentUpdate() {
        for (String type : List.of("SubgraphFruit", "SubgraphVehicle")) {
            seed(emf);
            try (EntityManager manager = emf.createEntityManager(); EntityAgent agent = emf.createEntityAgent()) {
                List<?> items = agent.createQuery("select e from " + type + " e", Object.class)
                        .setHint(FETCH_GRAPH, manager.getEntityGraph(type.equals("SubgraphFruit") ? "Fruit.sort" : "Vehicle.load"))
                        .getResultList();
                assertEquals(type.equals("SubgraphFruit") ? 4 : 5, items.size());
                agent.getTransaction().begin();
                items.forEach(agent::update);
                agent.getTransaction().commit();
                manager.createQuery("select e from " + type + " e").getResultList().forEach(item -> assertValues((Item) item));
            }
        }
    }

    @Test
    public void entityAgentUpdateAfterNativeQuery() {
        seed(emf);
        try (EntityManager manager = emf.createEntityManager(); EntityAgent agent = emf.createEntityAgent()) {
            List<?> items = agent.createNativeQuery(NATIVE_VEHICLES, SubgraphVehicle.class)
                    .setHint(FETCH_GRAPH, manager.getEntityGraph("Vehicle.load")).getResultList();
            assertEquals(5, items.size());
            agent.getTransaction().begin();
            items.forEach(agent::update);
            agent.getTransaction().commit();
            manager.createQuery("select v from SubgraphVehicle v").getResultList().forEach(item -> assertValues((Item) item));
        }
    }

    /** An agent also reads the eager relationships that are not in the graph, so their rows are locked too, but no lazy ones. */
    @Test
    public void entityAgentLocksEagerCollection() {
        Platform platform = emf.unwrap(JpaEntityManagerFactory.class).getDatabaseSession().getPlatform();
        assumeTrue("Requires FOR UPDATE NOWAIT", platform.isH2() || platform.isPostgreSQL() || platform.isMySQL());
        for (PessimisticLockScope scope : List.of(PessimisticLockScope.NORMAL, PessimisticLockScope.FETCHED)) {
            for (String graph : List.of("", "Fruit.sort")) {
                seed(emf);
                try (EntityAgent agent = emf.createEntityAgent()) {
                    agent.getTransaction().begin();
                    try {
                        TypedQuery<SubgraphFruit> query = agent.createQuery("select f from SubgraphFruit f where f.id = 4",
                                SubgraphFruit.class).setLockMode(LockModeType.PESSIMISTIC_WRITE).setLockScope(scope);
                        if (!graph.isEmpty()) {
                            query.setHint(FETCH_GRAPH, agent.getEntityGraph(graph));
                        }
                        assertEquals(List.of("tag"), ((SubgraphPear) query.getSingleResult()).getTags());
                        assertEquals(scope + " " + graph, scope == PessimisticLockScope.FETCHED, isLocked("TAG"));
                        assertFalse(scope + " " + graph, isLocked("SEED"));
                    } finally {
                        agent.getTransaction().rollback();
                    }
                }
            }
        }
    }

    private boolean isLocked(String name) {
        try (EntityManager manager = emf.createEntityManager()) {
            manager.getTransaction().begin();
            try {
                assertEquals(1, manager.createNativeQuery("select " + name + " from SUBGRAPH_PEAR_" + name
                                + " where PEAR_ID = 4 for update nowait")
                        .getResultList().size());
                return false;
            } catch (PersistenceException e) {
                return true;
            } finally {
                manager.getTransaction().rollback();
            }
        }
    }

    private static void assertValues(Item item) {
        for (String attribute : item.attributes()) {
            assertEquals(item.getClass().getSimpleName(), attribute, item.value(attribute));
        }
    }

    private static List<?> query(EntityManager manager, String jpql, String graph) {
        return manager.createQuery(jpql).setHint(FETCH_GRAPH, manager.getEntityGraph(graph)).getResultList();
    }

    private static SubgraphFruit find(EntityManager manager, String graph, int id) {
        return manager.find(SubgraphFruit.class, id, Map.of(FETCH_GRAPH, manager.getEntityGraph(graph)));
    }

    /** Compares the loaded attributes and their values, then merges the renamed entities and reads them again. */
    private void assertRead(Function<EntityManager, List<?>> read, String... expected) {
        for (EntityManagerFactory factory : List.of(emf, cacheEmf)) {
            seed(factory);
            List<Item> items;
            try (EntityManager manager = factory.createEntityManager()) {
                items = read.apply(manager).stream().map(Item.class::cast).toList();
            }
            if (factory == emf) {
                // With the shared cache, more than the attributes of the graph can be loaded.
                assertEquals(List.of(expected), items.stream().map(item -> item.getClass().getSimpleName() + item.attributes().stream()
                        .filter(each -> factory.getPersistenceUnitUtil().isLoaded(item, each)).toList()).toList());
            }
            for (Item item : items) {
                for (String attribute : item.attributes()) {
                    if (factory.getPersistenceUnitUtil().isLoaded(item, attribute)) {
                        assertEquals(attribute, item.value(attribute));
                    }
                }
            }
            items.forEach(item -> item.rename("renamed"));
            factory.runInTransaction(manager -> items.forEach(manager::merge));
            factory.getCache().evictAll();
            try (EntityManager manager = factory.createEntityManager()) {
                for (Item item : items) {
                    Item saved = manager.find(item.getClass(), item.getId());
                    for (String attribute : saved.attributes()) {
                        assertEquals(attribute.equals("name") ? "renamed" : attribute, saved.value(attribute));
                    }
                }
            }
        }
    }

    /** The value of each attribute in the database is its name. An attribute that was not read is null. */
    public interface Item {
        int getId();

        List<String> attributes();

        String value(String attribute);

        void rename(String name);
    }

    @Entity(name = "SubgraphFruit")
    @Table(name = "SUBGRAPH_FRUIT")
    @Inheritance(strategy = InheritanceType.SINGLE_TABLE)
    @NamedEntityGraph(name = "Fruit.sort", attributeNodes = @NamedAttributeNode("name"), subclassSubgraphs = {
            @NamedSubgraph(name = "apple", type = SubgraphApple.class, attributeNodes = @NamedAttributeNode("sort")),
            @NamedSubgraph(name = "gala", type = SubgraphGala.class, attributeNodes = @NamedAttributeNode("region"))})
    public static class SubgraphFruit implements Item {
        @Id
        private int id;
        private String name;
        private String note;

        protected SubgraphFruit() {
        }

        SubgraphFruit(int id) {
            this.id = id;
            this.name = "name";
            this.note = "note";
        }

        @Override
        public int getId() {
            return id;
        }

        @Override
        public List<String> attributes() {
            return List.of("name", "note");
        }

        @Override
        public String value(String attribute) {
            return attribute.equals("name") ? name : note;
        }

        @Override
        public void rename(String newName) {
            name = newName;
        }
    }

    @Entity(name = "SubgraphApple")
    @DiscriminatorValue("A")
    public static class SubgraphApple extends SubgraphFruit {
        private String sort;

        protected SubgraphApple() {
        }

        SubgraphApple(int id) {
            super(id);
            this.sort = "sort";
        }

        @Override
        public List<String> attributes() {
            return List.of("name", "note", "sort");
        }

        @Override
        public String value(String attribute) {
            return attribute.equals("sort") ? sort : super.value(attribute);
        }
    }

    @Entity(name = "SubgraphGala")
    @DiscriminatorValue("G")
    public static class SubgraphGala extends SubgraphApple {
        private String region;
        @ManyToOne(fetch = FetchType.LAZY)
        private SubgraphOwner owner;

        protected SubgraphGala() {
        }

        SubgraphGala(int id) {
            super(id);
            this.region = "region";
        }

        public SubgraphOwner getOwner() {
            return owner;
        }

        void setOwner(SubgraphOwner newOwner) {
            owner = newOwner;
        }

        @Override
        public List<String> attributes() {
            return List.of("name", "note", "sort", "region");
        }

        @Override
        public String value(String attribute) {
            return attribute.equals("region") ? region : super.value(attribute);
        }
    }

    @Entity(name = "SubgraphPear")
    @DiscriminatorValue("P")
    public static class SubgraphPear extends SubgraphFruit {
        private String shape;
        @Embedded
        private SubgraphSize size;
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "SUBGRAPH_PEAR_TAG", joinColumns = @JoinColumn(name = "PEAR_ID"))
        @Column(name = "TAG")
        private List<String> tags = new ArrayList<>();
        @ElementCollection(fetch = FetchType.LAZY)
        @CollectionTable(name = "SUBGRAPH_PEAR_SEED", joinColumns = @JoinColumn(name = "PEAR_ID"))
        @Column(name = "SEED")
        private List<String> seeds = new ArrayList<>();
        @Embedded
        private SubgraphLabel label;

        protected SubgraphPear() {
        }

        SubgraphPear(int id) {
            super(id);
            this.shape = "shape";
            this.size = new SubgraphSize("width", "height", new SubgraphInner("length", "depth"));
            this.tags.add("tag");
            this.seeds.add("seed");
            this.label = new SubgraphLabel("text", "color");
        }

        public SubgraphSize getSize() {
            return size;
        }

        public List<String> getTags() {
            return tags;
        }

        public SubgraphLabel getLabel() {
            return label;
        }

        @Override
        public List<String> attributes() {
            return List.of("name", "note", "shape");
        }

        @Override
        public String value(String attribute) {
            return attribute.equals("shape") ? shape : super.value(attribute);
        }
    }

    @Embeddable
    public record SubgraphLabel(@Column(name = "LABEL_TEXT") String text, @Column(name = "LABEL_COLOR") String color) {
    }

    @Entity(name = "SubgraphBox")
    @Table(name = "SUBGRAPH_BOX")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class SubgraphBox {
        @Id
        private int id;
        private String name;
        private String note;
        @Embedded
        private SubgraphSize size;
        @Embedded
        @AttributeOverride(name = "length", column = @Column(name = "LID_LENGTH"))
        @AttributeOverride(name = "depth", column = @Column(name = "LID_DEPTH"))
        private SubgraphInner lid;

        protected SubgraphBox() {
        }

        SubgraphBox(int id) {
            this.id = id;
            this.name = "name";
            this.note = "note";
            this.size = new SubgraphSize("width", "height", new SubgraphInner("length", "depth"));
            this.lid = new SubgraphInner("lid length", "lid depth");
        }
    }

    @Entity(name = "SubgraphShelf")
    @Table(name = "SUBGRAPH_SHELF")
    public static class SubgraphShelf {
        @Id
        private int id;
        @ManyToOne(fetch = FetchType.LAZY)
        private SubgraphBox box;

        protected SubgraphShelf() {
        }

        SubgraphShelf(int id, SubgraphBox box) {
            this.id = id;
            this.box = box;
        }

        SubgraphBox getBox() {
            return box;
        }
    }

    /** Has a shared cache, unlike its subclass, which refers to an entity that isn't cached. */
    @Entity(name = "SubgraphRoom")
    @Table(name = "SUBGRAPH_ROOM")
    public static class SubgraphRoom {
        @Id
        private int id;
        private String name;
        @Embedded
        private SubgraphSize size;

        protected SubgraphRoom() {
        }

        SubgraphRoom(int id) {
            this.id = id;
            this.name = "name";
            this.size = new SubgraphSize("width", "height", new SubgraphInner("length", "depth"));
        }
    }

    @Entity(name = "SubgraphSafe")
    public static class SubgraphSafe extends SubgraphRoom {
        @Embedded
        private SubgraphDoor door;

        protected SubgraphSafe() {
        }

        SubgraphSafe(int id, SubgraphSecret secret) {
            super(id);
            this.door = new SubgraphDoor();
            this.door.color = "color";
            this.door.handle = "handle";
            this.door.secret = secret;
            this.door.lazySecret = secret;
        }
    }

    @Embeddable
    public static class SubgraphDoor {
        private String color;
        private String handle;
        @ManyToOne
        private SubgraphSecret secret;
        @ManyToOne(fetch = FetchType.LAZY)
        private SubgraphSecret lazySecret;
    }

    @Entity(name = "SubgraphSecret")
    @Table(name = "SUBGRAPH_SECRET")
    @Cache(isolation = CacheIsolationType.ISOLATED)
    public static class SubgraphSecret {
        @Id
        private int id;

        protected SubgraphSecret() {
        }

        SubgraphSecret(int id) {
            this.id = id;
        }
    }

    @Embeddable
    public static class SubgraphSize {
        private String width;
        private String height;
        @Embedded
        private SubgraphInner inner;

        protected SubgraphSize() {
        }

        SubgraphSize(String width, String height, SubgraphInner inner) {
            this.width = width;
            this.height = height;
            this.inner = inner;
        }

        public String getWidth() {
            return width;
        }

        public void setWidth(String newWidth) {
            width = newWidth;
        }

        public String getHeight() {
            return height;
        }

        public void setHeight(String newHeight) {
            height = newHeight;
        }

        public SubgraphInner getInner() {
            return inner;
        }
    }

    @Embeddable
    public static class SubgraphInner {
        private String length;
        private String depth;

        protected SubgraphInner() {
        }

        SubgraphInner(String length, String depth) {
            this.length = length;
            this.depth = depth;
        }

        public String getDepth() {
            return depth;
        }
    }

    @Entity(name = "SubgraphShape")
    @Table(name = "SUBGRAPH_SHAPE")
    @Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
    @NamedEntityGraph(name = "Shape.radius", attributeNodes = @NamedAttributeNode("name"), subclassSubgraphs =
            @NamedSubgraph(name = "circle", type = SubgraphCircle.class, attributeNodes = @NamedAttributeNode("radius")))
    public static class SubgraphShape implements Item {
        @Id
        private int id;
        private String name;

        protected SubgraphShape() {
        }

        SubgraphShape(int id) {
            this.id = id;
            this.name = "name";
        }

        @Override
        public int getId() {
            return id;
        }

        @Override
        public List<String> attributes() {
            return List.of("name");
        }

        @Override
        public String value(String attribute) {
            return name;
        }

        @Override
        public void rename(String newName) {
            name = newName;
        }
    }

    @Entity(name = "SubgraphCircle")
    @Table(name = "SUBGRAPH_CIRCLE")
    public static class SubgraphCircle extends SubgraphShape {
        private String radius;

        protected SubgraphCircle() {
        }

        SubgraphCircle(int id) {
            super(id);
            this.radius = "radius";
        }

        @Override
        public List<String> attributes() {
            return List.of("name", "radius");
        }

        @Override
        public String value(String attribute) {
            return attribute.equals("radius") ? radius : super.value(attribute);
        }
    }

    @Entity(name = "SubgraphSquare")
    @Table(name = "SUBGRAPH_SQUARE")
    public static class SubgraphSquare extends SubgraphShape {
        private String side;

        protected SubgraphSquare() {
        }

        SubgraphSquare(int id) {
            super(id);
            this.side = "side";
        }

        @Override
        public List<String> attributes() {
            return List.of("name", "side");
        }

        @Override
        public String value(String attribute) {
            return attribute.equals("side") ? side : super.value(attribute);
        }
    }

    @Entity(name = "SubgraphVehicle")
    @Table(name = "SUBGRAPH_VEHICLE")
    @Inheritance(strategy = InheritanceType.JOINED)
    @NamedEntityGraph(name = "Vehicle.load", attributeNodes = @NamedAttributeNode("name"), subclassSubgraphs = {
            @NamedSubgraph(name = "truck", type = SubgraphTruck.class, attributeNodes = @NamedAttributeNode("load")),
            @NamedSubgraph(name = "bus", type = SubgraphBus.class, attributeNodes = @NamedAttributeNode("seats")),
            @NamedSubgraph(name = "coach", type = SubgraphCoach.class, attributeNodes = @NamedAttributeNode("tour"))})
    public static class SubgraphVehicle implements Item {
        @Id
        private int id;
        private String name;

        protected SubgraphVehicle() {
        }

        SubgraphVehicle(int id) {
            this.id = id;
            this.name = "name";
        }

        @Override
        public int getId() {
            return id;
        }

        @Override
        public List<String> attributes() {
            return List.of("name");
        }

        @Override
        public String value(String attribute) {
            return name;
        }

        @Override
        public void rename(String newName) {
            name = newName;
        }
    }

    @Entity(name = "SubgraphTruck")
    @Table(name = "SUBGRAPH_TRUCK")
    public static class SubgraphTruck extends SubgraphVehicle {
        @Column(name = "LOAD_NAME")
        private String load;

        protected SubgraphTruck() {
        }

        SubgraphTruck(int id) {
            super(id);
            this.load = "load";
        }

        @Override
        public List<String> attributes() {
            return List.of("name", "load");
        }

        @Override
        public String value(String attribute) {
            return attribute.equals("load") ? load : super.value(attribute);
        }
    }

    @Entity(name = "SubgraphTanker")
    @Table(name = "SUBGRAPH_TANKER")
    public static class SubgraphTanker extends SubgraphTruck {
        private String fluid;

        protected SubgraphTanker() {
        }

        SubgraphTanker(int id) {
            super(id);
            this.fluid = "fluid";
        }

        @Override
        public List<String> attributes() {
            return List.of("name", "load", "fluid");
        }

        @Override
        public String value(String attribute) {
            return attribute.equals("fluid") ? fluid : super.value(attribute);
        }
    }

    @Entity(name = "SubgraphBus")
    @Table(name = "SUBGRAPH_BUS")
    public static class SubgraphBus extends SubgraphVehicle {
        private String seats;

        protected SubgraphBus() {
        }

        SubgraphBus(int id) {
            super(id);
            this.seats = "seats";
        }

        @Override
        public List<String> attributes() {
            return List.of("name", "seats");
        }

        @Override
        public String value(String attribute) {
            return attribute.equals("seats") ? seats : super.value(attribute);
        }
    }

    /** Has no table of its own. */
    @Entity(name = "SubgraphCoach")
    @Table(name = "SUBGRAPH_BUS")
    public static class SubgraphCoach extends SubgraphBus {
        private String tour;

        protected SubgraphCoach() {
        }

        SubgraphCoach(int id) {
            super(id);
            this.tour = "tour";
        }

        @Override
        public List<String> attributes() {
            return List.of("name", "seats", "tour");
        }

        @Override
        public String value(String attribute) {
            return attribute.equals("tour") ? tour : super.value(attribute);
        }
    }

    @Entity(name = "SubgraphOwner")
    @Table(name = "SUBGRAPH_OWNER")
    @NamedEntityGraph(name = "Owner.fruit", attributeNodes = @NamedAttributeNode(value = "fruit", subgraph = "fruit"),
            subgraphs = {@NamedSubgraph(name = "fruit", type = SubgraphFruit.class, attributeNodes = @NamedAttributeNode("name")),
                    @NamedSubgraph(name = "fruit", type = SubgraphApple.class, attributeNodes = @NamedAttributeNode("sort"))})
    @NamedEntityGraph(name = "Owner.vehicle", attributeNodes = @NamedAttributeNode(value = "vehicle", subgraph = "vehicle"),
            subgraphs = {@NamedSubgraph(name = "vehicle", type = SubgraphVehicle.class, attributeNodes = @NamedAttributeNode("name")),
                    @NamedSubgraph(name = "vehicle", type = SubgraphTruck.class, attributeNodes = @NamedAttributeNode("load"))})
    public static class SubgraphOwner {
        @Id
        private int id;
        @ManyToOne
        private SubgraphFruit fruit;
        @ManyToOne
        private SubgraphVehicle vehicle;

        protected SubgraphOwner() {
        }

        SubgraphOwner(int id, SubgraphFruit fruit, SubgraphVehicle vehicle) {
            this.id = id;
            this.fruit = fruit;
            this.vehicle = vehicle;
        }

        public int getId() {
            return id;
        }

        public SubgraphFruit getFruit() {
            return fruit;
        }

        public SubgraphVehicle getVehicle() {
            return vehicle;
        }
    }
}
