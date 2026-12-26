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

import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.jpa.namedgraphs.model.ReplacedGraphOther;
import org.eclipse.persistence.jpa.namedgraphs.model.ReplacedGraphRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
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
