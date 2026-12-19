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

// Contributors:
//     12/19/2026: Doug Clarke
//       - #3050: a LAZY option of a load graph also applies to a relationship with a mapping-level join fetch
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.graphfetchoptions;

import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.LockModeType;

import org.eclipse.persistence.jpa.graphfetchoptions.model.LazyJoinFetchChild;
import org.eclipse.persistence.jpa.graphfetchoptions.model.LazyJoinFetchInnerOwner;
import org.eclipse.persistence.jpa.graphfetchoptions.model.LazyJoinFetchOuterOwner;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

/**
 * A load graph that marks a relationship as LAZY, or removes it, suppresses the join of a mapping-level
 * {@link org.eclipse.persistence.annotations.JoinFetch}, also if the relationship is mapped as lazy. Otherwise the join
 * drops owners without children, applies a limit to the joined rows, loads the relationship and adds it to a lock.
 * Owner 1 has three children and owner 2 has none.
 */
@RunWith(EmfRunner.class)
public class TestEntityGraphLazyJoinFetch {
    private static final String LOAD_GRAPH = "jakarta.persistence.loadgraph";

    @Emf(name = "graph-lazy-join-fetch", createTables = DDLGen.DROP_CREATE,
            classes = {LazyJoinFetchInnerOwner.class, LazyJoinFetchOuterOwner.class, LazyJoinFetchChild.class})
    private EntityManagerFactory emf;

    @Before
    public void populate() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            if (em.find(LazyJoinFetchChild.class, 1) == null) {
                for (int id = 1; id <= 2; id++) {
                    LazyJoinFetchInnerOwner inner = new LazyJoinFetchInnerOwner();
                    LazyJoinFetchOuterOwner outer = new LazyJoinFetchOuterOwner();
                    inner.id = id;
                    outer.id = id;
                    for (int child = 1; id == 1 && child <= 3; child++) {
                        LazyJoinFetchChild entity = new LazyJoinFetchChild(child);
                        em.persist(entity);
                        inner.children.add(entity);
                        outer.children.add(entity);
                    }
                    em.persist(inner);
                    em.persist(outer);
                }
            }
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();
    }

    private static <T> EntityGraph<T> lazyGraph(EntityManager em, Class<T> type) {
        EntityGraph<T> graph = em.createEntityGraph(type);
        graph.addAttributeNode("children").addOption(FetchType.LAZY);
        return graph;
    }

    private static <T> EntityGraph<T> removedGraph(EntityManager em, Class<T> type) {
        EntityGraph<T> graph = em.createEntityGraph(type);
        graph.removeAttributeNode("children");
        return graph;
    }

    private static <T> List<T> query(EntityManager em, EntityGraph<T> graph, Class<T> type) {
        return em.createQuery("select o from " + type.getSimpleName() + " o order by o.id", type)
                .setHint(LOAD_GRAPH, graph).getResultList();
    }

    private void assertInnerOwners(List<LazyJoinFetchInnerOwner> owners) {
        assertEquals(List.of(1, 2), owners.stream().map(owner -> owner.id).toList());
        assertFalse(emf.getPersistenceUnitUtil().isLoaded(owners.get(0), "children"));
        assertEquals(3, owners.get(0).children.size());
        assertEquals(0, owners.get(1).children.size());
    }

    private void assertOuterOwners(List<LazyJoinFetchOuterOwner> owners) {
        assertEquals(List.of(1, 2), owners.stream().map(owner -> owner.id).toList());
        assertFalse(emf.getPersistenceUnitUtil().isLoaded(owners.get(0), "children"));
        assertEquals(3, owners.get(0).children.size());
        assertEquals(0, owners.get(1).children.size());
    }

    @Test
    public void innerJoinKeepsOwnerWithoutChildren() {
        try (EntityManager em = emf.createEntityManager()) {
            assertInnerOwners(query(em, lazyGraph(em, LazyJoinFetchInnerOwner.class), LazyJoinFetchInnerOwner.class));
        }
    }

    @Test
    public void innerJoinKeepsOwnerWithoutChildrenIfAttributeIsRemoved() {
        try (EntityManager em = emf.createEntityManager()) {
            assertInnerOwners(query(em, removedGraph(em, LazyJoinFetchInnerOwner.class), LazyJoinFetchInnerOwner.class));
        }
    }

    @Test
    public void findReturnsOwnerWithoutChildren() {
        try (EntityManager em = emf.createEntityManager()) {
            LazyJoinFetchInnerOwner owner = em.find(LazyJoinFetchInnerOwner.class, 2,
                    Map.of(LOAD_GRAPH, lazyGraph(em, LazyJoinFetchInnerOwner.class)));
            assertNotNull(owner);
            assertEquals(0, owner.children.size());
        }
    }

    @Test
    public void outerJoinedRelationshipStaysDeferred() {
        try (EntityManager em = emf.createEntityManager()) {
            assertOuterOwners(query(em, lazyGraph(em, LazyJoinFetchOuterOwner.class), LazyJoinFetchOuterOwner.class));
        }
    }

    @Test
    public void limitAppliesToOwners() {
        try (EntityManager em = emf.createEntityManager()) {
            assertOuterOwners(em.createQuery("select o from LazyJoinFetchOuterOwner o order by o.id", LazyJoinFetchOuterOwner.class)
                    .setHint(LOAD_GRAPH, lazyGraph(em, LazyJoinFetchOuterOwner.class)).setMaxResults(2).getResultList());
        }
    }

    @Test
    public void lockingQueryDoesNotJoin() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            // No ORDER BY, which Derby does not accept together with FOR UPDATE.
            assertEquals(2, em.createQuery("select o from LazyJoinFetchOuterOwner o", LazyJoinFetchOuterOwner.class)
                    .setHint(LOAD_GRAPH, lazyGraph(em, LazyJoinFetchOuterOwner.class))
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList().size());
            em.getTransaction().rollback();
        }
    }

    /** Without a graph the mapping-level join fetch still applies, and an inner join drops the owner without children. */
    @Test
    public void joinFetchAppliesWithoutGraph() {
        try (EntityManager em = emf.createEntityManager()) {
            List<LazyJoinFetchInnerOwner> owners = em.createQuery("select o from LazyJoinFetchInnerOwner o",
                    LazyJoinFetchInnerOwner.class).getResultList();
            assertEquals(List.of(1), owners.stream().map(owner -> owner.id).toList());
            assertEquals(3, owners.get(0).children.size());
        }
    }
}
