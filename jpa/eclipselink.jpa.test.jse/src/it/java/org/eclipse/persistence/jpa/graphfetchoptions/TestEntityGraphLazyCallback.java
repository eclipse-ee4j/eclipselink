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
//     12/18/2026: Doug Clarke
//       - #3050: PostLoad runs twice when a load graph marks a lazy relationship as LAZY
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.jpa.graphfetchoptions;

import java.util.Map;

import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceUnitUtil;

import org.eclipse.persistence.jpa.entityagent.model.AgentCallbackFetchOwner;
import org.eclipse.persistence.jpa.entityagent.model.AgentCallbackFetchTarget;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A LAZY option of a load graph does not change a relationship that is mapped as lazy: it stays deferred, and a PostLoad
 * callback that reads it does not load the entity, and call the callback, a second time.
 * Unlike TestEntityAgentCallbackFetch this does not check database locks, so it runs on every database.
 */
@RunWith(EmfRunner.class)
public class TestEntityGraphLazyCallback {
    private static final String QUERY = "select r from AgentCallbackFetchOwner r where r.id = 1";

    @Emf(name = "graph-lazy-callback", createTables = DDLGen.DROP_CREATE,
            classes = {AgentCallbackFetchOwner.class, AgentCallbackFetchTarget.class},
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory emf;

    @Before
    public void populate() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            if (em.find(AgentCallbackFetchOwner.class, 1) == null) {
                AgentCallbackFetchTarget target = new AgentCallbackFetchTarget();
                target.id = 1;
                target.label = "target";
                em.persist(target);
                AgentCallbackFetchOwner owner = new AgentCallbackFetchOwner();
                owner.id = 1;
                owner.ownerLabel = "owner";
                owner.tags.add("tag");
                owner.notes.add("note");
                owner.targets.add(target);
                owner.favorite = target;
                em.persist(owner);
            }
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();
    }

    private static EntityGraph<AgentCallbackFetchOwner> lazyGraph(EntityManager em) {
        EntityGraph<AgentCallbackFetchOwner> graph = em.createEntityGraph(AgentCallbackFetchOwner.class);
        for (String attribute : new String[] {"tags", "targets", "notes", "favorite"}) {
            graph.addAttributeNode(attribute).addOption(FetchType.LAZY);
        }
        return graph;
    }

    private void assertLoadedOnce(AgentCallbackFetchOwner owner) {
        assertEquals("PostLoad calls", 1, owner.callbackCount);
        assertTrue(owner.tagsDeferredBeforeCallback);
        assertTrue(owner.targetsDeferredBeforeCallback);
        assertTrue(owner.favoriteDeferredBeforeCallback);
        assertEquals("target", owner.callbackFavorite);
        assertEquals(2, owner.callbackRows);
        PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
        assertTrue(util.isLoaded(owner, "favorite"));
        assertFalse("A relationship the callback does not read stays deferred", util.isLoaded(owner, "notes"));
        assertEquals(1, owner.notes.size());
        assertEquals("Reading a deferred relationship does not load the entity again", 1, owner.callbackCount);
    }

    @Test
    public void find() {
        try (EntityManager em = emf.createEntityManager()) {
            assertLoadedOnce(em.find(AgentCallbackFetchOwner.class, 1, Map.of("jakarta.persistence.loadgraph", lazyGraph(em))));
        }
    }

    @Test
    public void query() {
        try (EntityManager em = emf.createEntityManager()) {
            assertLoadedOnce(em.createQuery(QUERY).withEntityGraph(lazyGraph(em)).getSingleResult());
        }
    }

    @Test
    public void queryInTransaction() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            assertLoadedOnce(em.createQuery(QUERY).withEntityGraph(lazyGraph(em)).getSingleResult());
            em.getTransaction().rollback();
        }
    }

    @Test
    public void lockingQuery() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            assertLoadedOnce(em.createQuery(QUERY).withEntityGraph(lazyGraph(em))
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE).getSingleResult());
            em.getTransaction().rollback();
        }
    }
}
