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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import java.util.stream.Stream;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.jpa.namedgraphs.model.ReplacedGraphOther;
import org.eclipse.persistence.jpa.namedgraphs.model.ReplacedGraphRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.queries.AttributeGroup;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.queries.LoadGroup;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Graphs added or replaced with EntityManagerFactory.addNamedEntityGraph and used by name. */
@RunWith(EmfRunner.class)
public class TestReplacedNamedEntityGraph {
    private static final String FETCH = "jakarta.persistence.fetchgraph";
    private static final String LOAD = "jakarta.persistence.loadgraph";
    private static final List<String> HINTS = List.of(FETCH, LOAD);
    private static final String JPQL = "select r from ReplacedGraphRecord r";

    @Emf(name = "replaced-named-graph", createTables = DDLGen.DROP_CREATE,
            classes = {ReplacedGraphRecord.class, ReplacedGraphOther.class},
            properties = {@Property(name = "jakarta.persistence.validation.mode", value = "NONE"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    /** Gets a lot of graphs. */
    @Emf(name = "added-named-graphs", createTables = DDLGen.NONE,
            classes = {ReplacedGraphRecord.class, ReplacedGraphOther.class},
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory addedEmf;

    @Before
    public void seed() {
        addGraph("Rng.graph", "tags");
        emf.runInTransaction(manager -> {
            if (manager.find(ReplacedGraphRecord.class, 1) == null) {
                manager.persist(new ReplacedGraphRecord(1, "tag", "note"));
            }
        });
    }

    @After
    public void restoreGraph() {
        addGraph("Rng.graph", "tags");
    }

    @Test
    public void replacedGraphIsUsedByNameInQueries() {
        for (String hint : HINTS) {
            addGraph("Rng.graph", "tags");
            assertQuery(hint, "Rng.graph", "tags");
            addGraph("Rng.graph", "notes");
            assertQuery(hint, "Rng.graph", "notes");
            // Once more, the graph is not a declared one any more.
            addGraph("Rng.graph", "tags");
            assertQuery(hint, "Rng.graph", "tags");
        }
    }

    @Test
    public void replacedGraphIsUsedByNameInFind() {
        addGraph("Rng.graph", "notes");
        for (String hint : HINTS) {
            assertFind(hint, "Rng.graph", "notes");
        }
    }

    @Test
    public void graphAddedAtRuntimeIsFoundByName() {
        for (String hint : HINTS) {
            String name = "Rng.added." + hint;
            try (EntityManager manager = emf.createEntityManager()) {
                TypedQuery<ReplacedGraphRecord> query = manager.createQuery(JPQL, ReplacedGraphRecord.class);
                assertThrows(IllegalArgumentException.class, () -> query.setHint(hint, name));
            }
            addGraph(name, "notes");
            assertQuery(hint, name, "notes");
            assertFind(hint, name, "notes");
        }
    }

    @Test
    public void replacedGraphIsUsedByNamedQueries() {
        for (String name : List.of("Rng.member", "Rng.load", "Rng.fetch")) {
            assertNamedQuery(name, "tags");
        }
        addGraph("Rng.graph", "notes");
        for (String name : List.of("Rng.member", "Rng.load", "Rng.fetch")) {
            assertNamedQuery(name, "notes");
        }
        assertNamedQuery("Rng.plain", null);
    }

    @Test
    public void replacedGraphIsUsedByNamedQueriesAddedAtRuntime() {
        for (String hint : HINTS) {
            addGraph("Rng.graph", "tags");
            String byName = "Rng.byName." + hint;
            String byGraph = "Rng.byGraph." + hint;
            try (EntityManager manager = emf.createEntityManager()) {
                emf.addNamedQuery(byName, manager.createQuery(JPQL, ReplacedGraphRecord.class).setHint(hint, "Rng.graph"));
                emf.addNamedQuery(byGraph, manager.createQuery(JPQL, ReplacedGraphRecord.class)
                        .setHint(hint, manager.getEntityGraph("Rng.graph")));
            }
            assertNamedQuery(byName, "tags");
            addGraph("Rng.graph", "notes");
            assertNamedQuery(byName, "notes");
            // This one got a graph and not a name.
            assertNamedQuery(byGraph, "tags");
        }
    }

    @Test
    public void replacedGraphDoesNotReturnToNamedQueriesWithALaterGraph() {
        addGraph("Rng.graph", "tags");
        addGraph("Rng.later", "notes");
        for (String hint : HINTS) {
            String name = "Rng.later." + hint;
            String other = hint.equals(FETCH) ? LOAD : FETCH;
            try (EntityManager manager = emf.createEntityManager()) {
                emf.addNamedQuery(name, manager.createQuery(JPQL, ReplacedGraphRecord.class)
                        .setHint(hint, "Rng.graph").setHint(other, "Rng.later"));
            }
            assertNamedQuery(name, "notes");
            addGraph("Rng.graph", "tags");
            assertNamedQuery(name, "notes");
        }
    }

    @Test
    public void graphReplacedByOneOfAnotherEntityLeavesTheFirstEntity() {
        EntityGraph<ReplacedGraphRecord> first = emf.getMetamodel().entity(ReplacedGraphRecord.class).createEntityGraph();
        emf.addNamedEntityGraph("Rng.moved", first);
        try (EntityManager manager = emf.createEntityManager()) {
            assertTrue(names(manager.getEntityGraphs(ReplacedGraphRecord.class)).contains("Rng.moved"));
        }
        emf.addNamedEntityGraph("Rng.moved", emf.getMetamodel().entity(ReplacedGraphOther.class).createEntityGraph());
        try (EntityManager manager = emf.createEntityManager(); EntityAgent agent = emf.createEntityAgent()) {
            assertEquals(List.of("Rng.moved"), names(manager.getEntityGraphs(ReplacedGraphOther.class)));
            assertEquals(List.of("Rng.moved"), names(agent.getEntityGraphs(ReplacedGraphOther.class)));
            assertEquals(false, names(manager.getEntityGraphs(ReplacedGraphRecord.class)).contains("Rng.moved"));
            assertEquals(false, names(agent.getEntityGraphs(ReplacedGraphRecord.class)).contains("Rng.moved"));
        }
    }

    /** A named query with a graph and other settings for its groups stays as it was added. */
    @Test
    public void namedQueriesWithGroupSettingsDoNotChange() {
        String loadAttribute = "eclipselink.load-group.attribute";
        String fetchAttribute = "eclipselink.fetch-group.attribute";
        String fetchLoad = "eclipselink.fetch-group.load";
        Map<String, List<Map.Entry<String, Object>>> queries = Map.of(
                "Rng.keep.load", List.of(Map.entry(LOAD, "Rng.graph"), Map.entry(loadAttribute, "notes")),
                "Rng.keep.loadFetch", List.of(Map.entry(LOAD, "Rng.graph"), Map.entry(fetchAttribute, "notes")),
                "Rng.keep.fetch", List.of(Map.entry(FETCH, "Rng.graph"), Map.entry(fetchAttribute, "notes")),
                "Rng.keep.fetchLoad", List.of(Map.entry(FETCH, "Rng.graph"), Map.entry(loadAttribute, "notes")),
                "Rng.keep.off", List.of(Map.entry(FETCH, "Rng.graph"), Map.entry(fetchLoad, "false")),
                "Rng.keep.offAndOn", List.of(Map.entry(FETCH, "Rng.graph"), Map.entry(fetchLoad, "false"),
                        Map.entry(fetchAttribute, "notes"), Map.entry(fetchLoad, "true")),
                "Rng.keep.before", List.of(Map.entry(loadAttribute, "notes"), Map.entry(LOAD, "Rng.graph")),
                "Rng.keep.twice", List.of(Map.entry(LOAD, "Rng.graph"), Map.entry(loadAttribute, "notes"),
                        Map.entry(loadAttribute, "tags")));
        Map<String, List<String>> added = new HashMap<>();
        try (EntityManager manager = emf.createEntityManager()) {
            queries.forEach((name, hints) -> {
                emf.addNamedQuery(name, withHints(manager, hints));
                manager.clear();
                added.put(name, loaded(withHints(manager, hints).getSingleResult()));
            });
        }
        for (String attribute : List.of("tags", "tags", "notes", "tags")) {
            addGraph("Rng.graph", attribute);
            queries.keySet().forEach(name -> {
                try (EntityManager manager = emf.createEntityManager()) {
                    assertEquals(name + " with " + attribute, added.get(name),
                            loaded(manager.createNamedQuery(name, ReplacedGraphRecord.class).getSingleResult()));
                }
            });
        }
        try (EntityManager manager = emf.createEntityManager()) {
            assertEquals(List.of("tags", "notes"),
                    loaded(manager.createNamedQuery("Rng.keep.load", ReplacedGraphRecord.class).getSingleResult()));
            manager.clear();
            assertEquals(List.of("tags", "notes"),
                    loaded(manager.createNamedQuery("Rng.keep.fetch", ReplacedGraphRecord.class).getSingleResult()));
            manager.clear();
            assertEquals(List.of(),
                    loaded(manager.createNamedQuery("Rng.keep.off", ReplacedGraphRecord.class).getSingleResult()));
        }
    }

    /** A graph that the application cleared again has no effect on the named query. */
    @Test
    public void clearedGraphDoesNotReturnToNamedQueries() {
        addGraphWithoutText();
        for (String cleared : new String[] {null, ""}) {
            for (boolean clearedFirst : new boolean[] {true, false}) {
                LoadGroup loadGroup = new LoadGroup();
                loadGroup.addAttribute("tags");
                try (EntityManager manager = emf.createEntityManager()) {
                    TypedQuery<ReplacedGraphRecord> query = withHints(manager, List.of(Map.entry(LOAD, "Rng.graph")));
                    if (clearedFirst) {
                        query.setHint(LOAD, cleared).setHint("eclipselink.load-group", loadGroup);
                    } else {
                        query.setHint("eclipselink.load-group", loadGroup).setHint(LOAD, cleared);
                    }
                    emf.addNamedQuery("Rng.cleared", query);
                    for (String hint : HINTS) {
                        emf.addNamedQuery("Rng.cleared." + hint, withHints(manager, List.of(Map.entry(hint, "Rng.graph")))
                                .setHint(hint, cleared));
                    }
                }
                for (int round = 0; round < 3; round++) {
                    assertFetched("Rng.cleared", round, true);
                    for (String hint : HINTS) {
                        assertNamedQuery("Rng.cleared." + hint, null);
                    }
                    addGraphWithoutText();
                }
            }
        }
    }

    /** Changes that the application made to the groups of the graph itself stay too. */
    @Test
    public void replacedGraphKeepsChangesOfItsGroups() {
        for (boolean executed : new boolean[] {false, true}) {
            addGraph("Rng.graph", "tags");
            try (EntityManager manager = emf.createEntityManager()) {
                for (String hint : HINTS) {
                    for (String change : List.of("none", "added", "removed")) {
                        TypedQuery<ReplacedGraphRecord> source = withHints(manager, List.of(Map.entry(hint, "Rng.graph")));
                        if (executed) {
                            source.getSingleResult();
                            manager.clear();
                        }
                        ObjectLevelReadQuery query = source.unwrap(ObjectLevelReadQuery.class);
                        AttributeGroup group = hint.equals(FETCH) ? query.getFetchGroup() : query.getLoadGroup();
                        if (change.equals("added")) {
                            group.addAttribute("notes");
                        } else if (change.equals("removed")) {
                            group.removeAttribute("tags");
                        }
                        emf.addNamedQuery("Rng.changed." + change + "." + hint, source);
                    }
                }
            }
            for (String attribute : List.of("tags", "notes", "", "tags", "tags,notes", "tags")) {
                // Some of them are equal to a changed group.
                EntityGraph<ReplacedGraphRecord> graph = emf.getMetamodel().entity(ReplacedGraphRecord.class).createEntityGraph();
                Stream.of(attribute.split(",")).filter(each -> !each.isEmpty()).forEach(each -> graph.addAttributeNodes(each));
                emf.addNamedEntityGraph("Rng.graph", graph);
                for (String hint : HINTS) {
                    // This one has only the graph, so it follows it, also if it was executed before.
                    try (EntityManager manager = emf.createEntityManager()) {
                        assertEquals(attribute, String.join(",", loaded(manager.createNamedQuery("Rng.changed.none." + hint,
                                ReplacedGraphRecord.class).getSingleResult())));
                    }
                    assertNamedQuery("Rng.changed.removed." + hint, null);
                    try (EntityManager manager = emf.createEntityManager()) {
                        assertEquals(List.of("tags", "notes"), loaded(manager.createNamedQuery("Rng.changed.added." + hint,
                                ReplacedGraphRecord.class).getSingleResult()));
                    }
                }
            }
        }
    }

    /** A graph can also exclude attributes. */
    @Test
    public void replacedGraphWithExclusionsIsUsedByNamedQueries() {
        for (boolean executed : new boolean[] {false, true}) {
            addGraphWithoutText();
            try (EntityManager manager = emf.createEntityManager()) {
                TypedQuery<ReplacedGraphRecord> source = withHints(manager, List.of(Map.entry(LOAD, "Rng.graph")));
                if (executed) {
                    source.getSingleResult();
                }
                emf.addNamedQuery("Rng.exclusions", source);
            }
            assertFetched("Rng.exclusions", 0, false);
            addGraph("Rng.graph", "tags");
            assertFetched("Rng.exclusions", 1, true);
            addGraphWithoutText();
            assertFetched("Rng.exclusions", 2, false);
        }
    }

    /** A named query keeps the settings it was added with, also when its graph is replaced. */
    @Test
    public void replacedGraphKeepsNamedQueriesApart() {
        assertNamedQueriesStayApart((name, query) -> emf.addNamedQuery(name, query));
        // Not the same method.
        assertNamedQueriesStayApart((name, query) -> emf.addNamedQuery(name, (Query) query));
    }

    private void assertNamedQueriesStayApart(BiConsumer<String, TypedQuery<?>> addNamedQuery) {
        String fetchGroup = "eclipselink.fetch-group";
        String fetchAttribute = "eclipselink.fetch-group.attribute";
        for (boolean addedBeforeHint : new boolean[] {true, false}) {
            addGraph("Rng.graph", "tags");
            FetchGroup group = new FetchGroup();
            group.addAttribute("id");
            if (addedBeforeHint) {
                group.addAttribute("tags");
            }
            try (EntityManager manager = emf.createEntityManager()) {
                TypedQuery<ReplacedGraphRecord> source = withHints(manager,
                        List.of(Map.entry(LOAD, "Rng.graph"), Map.entry(fetchGroup, group)));
                if (!addedBeforeHint) {
                    // The query uses this group, so the change counts until the query is added.
                    group.addAttribute("tags");
                }
                addNamedQuery.accept("Rng.summary", source);
                addNamedQuery.accept("Rng.detail", source.setHint(fetchAttribute, "text"));
                group.addAttribute("notes");
            }
            for (int round = 0; round < 3; round++) {
                assertFetched("Rng.summary", round, false);
                assertFetched("Rng.detail", round, true);
                try (EntityManager manager = emf.createEntityManager()) {
                    // Queries created from the named one do not change it either.
                    manager.createNamedQuery("Rng.summary", ReplacedGraphRecord.class).setHint(fetchAttribute, "text");
                    manager.createQuery(emf.getNamedQueries(ReplacedGraphRecord.class).get("Rng.summary"))
                            .setHint(fetchAttribute, "text");
                }
                assertFetched("Rng.summary", round, false);
                addGraph("Rng.graph", "tags");
            }
        }
    }

    /** A group may be converted when the hint is set, only changes made before count then. */
    @Test
    public void replacedGraphKeepsTheGroupsOfNamedQueries() {
        for (AttributeGroup group : List.of(new LoadGroup(), new AttributeGroup())) {
            addGraph("Rng.graph", "tags");
            group.addAttribute("tags");
            try (EntityManager manager = emf.createEntityManager()) {
                TypedQuery<ReplacedGraphRecord> source = withHints(manager,
                        List.of(Map.entry(LOAD, "Rng.graph"), Map.entry("eclipselink.load-group", group)));
                group.addAttribute("notes");
                emf.addNamedQuery("Rng.groups", source);
            }
            for (int round = 0; round < 3; round++) {
                try (EntityManager manager = emf.createEntityManager()) {
                    assertEquals(group.isLoadGroup() ? List.of("tags", "notes") : List.of("tags"),
                            loaded(manager.createNamedQuery("Rng.groups", ReplacedGraphRecord.class).getSingleResult()));
                }
                addGraph("Rng.graph", "tags");
            }
        }
    }

    /** An attribute that a hint added and the application removed again does not come back. */
    @Test
    public void replacedGraphDoesNotRestoreRemovedAttributes() {
        String loadAttribute = "eclipselink.load-group.attribute";
        String fetchAttribute = "eclipselink.fetch-group.attribute";
        LoadGroup loadGroup = new LoadGroup();
        loadGroup.addAttribute("tags");
        FetchGroup fetchGroup = new FetchGroup();
        fetchGroup.addAttribute("id");
        fetchGroup.addAttribute("tags");
        FetchGroup earlier = fetchGroup.clone();
        addGraph("Rng.graph", "tags");
        try (EntityManager manager = emf.createEntityManager()) {
            TypedQuery<ReplacedGraphRecord> load = withHints(manager, List.of(Map.entry(LOAD, "Rng.graph"),
                    Map.entry("eclipselink.load-group", loadGroup), Map.entry(loadAttribute, "notes")));
            loadGroup.removeAttribute("notes");
            TypedQuery<ReplacedGraphRecord> fetch = withHints(manager, List.of(Map.entry(LOAD, "Rng.graph"),
                    Map.entry("eclipselink.fetch-group", fetchGroup), Map.entry(fetchAttribute, "text")));
            fetchGroup.removeAttribute("text");
            TypedQuery<ReplacedGraphRecord> before = withHints(manager, List.of(Map.entry("eclipselink.fetch-group", earlier),
                    Map.entry(LOAD, "Rng.graph"), Map.entry(fetchAttribute, "text")));
            earlier.removeAttribute("text");
            // These groups come from the graph.
            TypedQuery<ReplacedGraphRecord> loadGraph = withHints(manager, List.of(Map.entry(LOAD, "Rng.graph"),
                    Map.entry(loadAttribute, "notes")));
            loadGraph.unwrap(ObjectLevelReadQuery.class).getLoadGroup().removeAttribute("notes");
            TypedQuery<ReplacedGraphRecord> fetchGraph = withHints(manager, List.of(Map.entry(FETCH, "Rng.graph"),
                    Map.entry(fetchAttribute, "text")));
            fetchGraph.unwrap(ObjectLevelReadQuery.class).getFetchGroup().removeAttribute("text");
            emf.addNamedQuery("Rng.removed.load", load);
            emf.addNamedQuery("Rng.removed.fetch", fetch);
            emf.addNamedQuery("Rng.removed.before", before);
            emf.addNamedQuery("Rng.removed.loadGraph", loadGraph);
            emf.addNamedQuery("Rng.removed.fetchGraph", fetchGraph);
        }
        for (int round = 0; round < 3; round++) {
            assertFetched("Rng.removed.load", round, true);
            assertFetched("Rng.removed.fetch", round, false);
            assertFetched("Rng.removed.before", round, false);
            assertFetched("Rng.removed.loadGraph", round, true);
            assertFetched("Rng.removed.fetchGraph", round, false);
            if (round > 0) {
                // This graph has the removed attributes.
                EntityGraph<ReplacedGraphRecord> graph = emf.getMetamodel().entity(ReplacedGraphRecord.class).createEntityGraph();
                graph.addAttributeNodes("tags", "notes", "text");
                emf.addNamedEntityGraph("Rng.graph", graph);
            }
            addGraph("Rng.graph", "tags");
        }
    }

    /** An attribute that a hint adds to those that the graph excludes stays as it is, too. */
    @Test
    public void replacedGraphKeepsAttributesThatItExcluded() {
        List<Map.Entry<String, Object>> hints = List.of(Map.entry(LOAD, "Rng.graph"),
                Map.entry("eclipselink.fetch-group.attribute", "text"));
        for (boolean executed : new boolean[] {false, true}) {
            addGraphWithoutText();
            boolean text;
            try (EntityManager manager = emf.createEntityManager()) {
                TypedQuery<ReplacedGraphRecord> source = withHints(manager, hints);
                if (executed) {
                    source.getSingleResult();
                }
                emf.addNamedQuery("Rng.excluded", source);
                manager.clear();
                text = emf.getPersistenceUnitUtil().isLoaded(source.getSingleResult(), "text");
            }
            for (int round = 0; round < 3; round++) {
                assertFetched("Rng.excluded", round, text);
                if (round == 0) {
                    addGraph("Rng.graph", "tags");
                } else {
                    addGraphWithoutText();
                }
            }
        }
    }

    private void addGraphWithoutText() {
        EntityGraph<ReplacedGraphRecord> graph = emf.getMetamodel().entity(ReplacedGraphRecord.class).createEntityGraph();
        graph.addAttributeNodes("tags");
        graph.removeAttributeNode("text");
        emf.addNamedEntityGraph("Rng.graph", graph);
    }

    /** One thread moves a graph between two entities, others list the graphs. */
    @Test
    public void graphsAreListedWhileOneMoves() throws Exception {
        EntityGraph<ReplacedGraphRecord> first = emf.getMetamodel().entity(ReplacedGraphRecord.class).createEntityGraph();
        EntityGraph<ReplacedGraphOther> second = emf.getMetamodel().entity(ReplacedGraphOther.class).createEntityGraph();
        whileReplacing(20_000, index -> {
            if (index % 2 == 0) {
                emf.addNamedEntityGraph("Rng.moving", second);
            } else {
                emf.addNamedEntityGraph("Rng.moving", first);
            }
        }, () -> {
            try (EntityManager manager = emf.createEntityManager(); EntityAgent agent = emf.createEntityAgent()) {
                for (int index = 0; index < 100; index++) {
                    assertTrue(names(manager.getEntityGraphs(ReplacedGraphRecord.class)).contains("Rng.graph"));
                    assertTrue(names(agent.getEntityGraphs(ReplacedGraphRecord.class)).contains("Rng.graph"));
                }
            }
        });
    }

    /** A named query is prepared while its graph is replaced. */
    @Test
    public void graphIsReplacedWhileNamedQueryIsPrepared() throws Exception {
        List<EntityGraph<ReplacedGraphRecord>> graphs = Stream.of("tags", "text").map(attribute -> {
            EntityGraph<ReplacedGraphRecord> graph = addedEmf.getMetamodel().entity(ReplacedGraphRecord.class).createEntityGraph();
            graph.addAttributeNodes("notes", attribute);
            return graph;
        }).toList();
        addedEmf.addNamedEntityGraph("Rng.used", graphs.get(0));
        try (EntityManager manager = addedEmf.createEntityManager()) {
            addedEmf.addNamedQuery("Rng.used", manager.createQuery(JPQL, ReplacedGraphRecord.class).setHint(FETCH, "Rng.used"));
        }
        whileReplacing(500_000, index -> addedEmf.addNamedEntityGraph("Rng.used", graphs.get(index % 2)), () -> {
            try (EntityManager manager = addedEmf.createEntityManager()) {
                for (int index = 0; index < 10_000; index++) {
                    // Prepares the named query if its graph was replaced.
                    manager.createNamedQuery("Rng.used", ReplacedGraphRecord.class).getHints();
                }
            }
        });
        // The last graph is the second one.
        try (EntityManager manager = addedEmf.createEntityManager()) {
            FetchGroup group = manager.createNamedQuery("Rng.used", ReplacedGraphRecord.class)
                    .unwrap(ObjectLevelReadQuery.class).getFetchGroup();
            assertTrue(group.containsAttribute("text"));
            assertEquals(false, group.containsAttribute("tags"));
        }
    }

    private static void whileReplacing(int rounds, IntConsumer replace, Runnable use) throws Exception {
        AtomicBoolean done = new AtomicBoolean();
        try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
            List<Future<?>> users = new ArrayList<>();
            for (int thread = 0; thread < 2; thread++) {
                users.add(threads.submit(() -> {
                    while (!done.get()) {
                        use.run();
                    }
                }));
            }
            try {
                for (int index = 0; index < rounds; index++) {
                    replace.accept(index);
                }
            } finally {
                done.set(true);
            }
            for (Future<?> user : users) {
                user.get();
            }
        }
    }

    @Test
    public void lookupsAgreeAfterConcurrentReplacements() throws Exception {
        List<Class<?>> types = List.of(ReplacedGraphRecord.class, ReplacedGraphOther.class);
        try (ExecutorService threads = Executors.newFixedThreadPool(types.size())) {
            for (int round = 0; round < 2000; round++) {
                CyclicBarrier start = new CyclicBarrier(types.size());
                List<Callable<Void>> calls = new ArrayList<>();
                for (Class<?> type : types) {
                    EntityGraph<?> graph = emf.getMetamodel().entity(type).createEntityGraph();
                    calls.add(() -> {
                        start.await();
                        emf.addNamedEntityGraph("Rng.concurrent", graph);
                        return null;
                    });
                }
                for (Future<Void> call : threads.invokeAll(calls)) {
                    call.get();
                }
                try (EntityManager manager = emf.createEntityManager()) {
                    for (Class<?> type : types) {
                        assertEquals("round " + round + " " + type.getSimpleName(),
                                emf.getNamedEntityGraphs(type).containsKey("Rng.concurrent"),
                                names(manager.getEntityGraphs(type)).contains("Rng.concurrent"));
                    }
                }
            }
        }
    }

    /** A replaced graph and one that is not declared are found while other threads add more graphs. */
    @Test
    public void graphIsFoundByNameWhileOthersAreAdded() throws Exception {
        EntityGraph<ReplacedGraphRecord> notes = addedEmf.getMetamodel().entity(ReplacedGraphRecord.class).createEntityGraph();
        notes.addAttributeNodes("notes");
        List<String> names = List.of("Rng.graph", "Rng.notDeclared");
        names.forEach(name -> addedEmf.addNamedEntityGraph(name, notes));
        AtomicBoolean done = new AtomicBoolean();
        try (ExecutorService threads = Executors.newFixedThreadPool(4)) {
            List<Future<?>> readers = new ArrayList<>();
            for (int thread = 0; thread < 4; thread++) {
                readers.add(threads.submit(() -> {
                    try (EntityManager manager = addedEmf.createEntityManager()) {
                        while (!done.get()) {
                            for (String name : names) {
                                ObjectLevelReadQuery query = (ObjectLevelReadQuery) manager.createQuery(JPQL, ReplacedGraphRecord.class)
                                        .setHint(FETCH, name).unwrap(DatabaseQuery.class);
                                assertTrue(name, query.getFetchGroup().containsAttribute("notes"));
                            }
                        }
                    }
                }));
            }
            try {
                for (int index = 0; index < 100_000; index++) {
                    addedEmf.addNamedEntityGraph("Rng.more" + index, notes);
                }
            } finally {
                done.set(true);
            }
            for (Future<?> reader : readers) {
                reader.get();
            }
        }
    }

    private void assertFetched(String name, int round, boolean text) {
        try (EntityManager manager = emf.createEntityManager()) {
            ReplacedGraphRecord row = manager.createNamedQuery(name, ReplacedGraphRecord.class).getSingleResult();
            String message = name + " after " + round + " replacements";
            assertEquals(message, text, emf.getPersistenceUnitUtil().isLoaded(row, "text"));
            assertEquals(message, List.of("tags"), loaded(row));
        }
    }

    private static TypedQuery<ReplacedGraphRecord> withHints(EntityManager manager, List<Map.Entry<String, Object>> hints) {
        TypedQuery<ReplacedGraphRecord> query = manager.createQuery(JPQL, ReplacedGraphRecord.class);
        hints.forEach(hint -> query.setHint(hint.getKey(), hint.getValue()));
        return query;
    }

    private List<String> loaded(ReplacedGraphRecord row) {
        return Stream.of("tags", "notes").filter(each -> emf.getPersistenceUnitUtil().isLoaded(row, each)).toList();
    }

    private static <T> List<String> names(List<EntityGraph<? super T>> graphs) {
        return graphs.stream().map(EntityGraph::getName).toList();
    }

    private void addGraph(String name, String attribute) {
        EntityGraph<ReplacedGraphRecord> graph = emf.getMetamodel().entity(ReplacedGraphRecord.class).createEntityGraph();
        graph.addAttributeNodes(attribute);
        emf.addNamedEntityGraph(name, graph);
    }

    private void assertQuery(String hint, String graph, String loaded) {
        try (EntityManager manager = emf.createEntityManager()) {
            assertLoaded(hint, manager.createQuery(JPQL, ReplacedGraphRecord.class).setHint(hint, graph).getSingleResult(), loaded);
            manager.clear();
            manager.getTransaction().begin();
            assertLoaded(hint, manager.createQuery(JPQL, ReplacedGraphRecord.class).setHint(hint, graph).getSingleResult(), loaded);
            manager.getTransaction().rollback();
        }
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertLoaded(hint, agent.createQuery(JPQL, ReplacedGraphRecord.class).setHint(hint, graph).getSingleResult(), loaded);
        }
    }

    private void assertFind(String hint, String graph, String loaded) {
        try (EntityManager manager = emf.createEntityManager()) {
            assertLoaded(hint, manager.find(ReplacedGraphRecord.class, 1, Map.of(hint, graph)), loaded);
        }
        try (EntityAgent agent = emf.createEntityAgent()) {
            agent.setProperty(hint, graph);
            assertLoaded(hint, agent.find(ReplacedGraphRecord.class, 1), loaded);
        }
    }

    private void assertNamedQuery(String name, String loaded) {
        try (EntityManager manager = emf.createEntityManager()) {
            assertLoaded(name, manager.createNamedQuery(name, ReplacedGraphRecord.class).getSingleResult(), loaded);
        }
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertLoaded(name, agent.createNamedQuery(name, ReplacedGraphRecord.class).getSingleResult(), loaded);
        }
    }

    private void assertLoaded(String message, ReplacedGraphRecord row, String attribute) {
        for (String each : List.of("tags", "notes")) {
            assertEquals(message + " " + each, each.equals(attribute), emf.getPersistenceUnitUtil().isLoaded(row, each));
        }
    }
}
