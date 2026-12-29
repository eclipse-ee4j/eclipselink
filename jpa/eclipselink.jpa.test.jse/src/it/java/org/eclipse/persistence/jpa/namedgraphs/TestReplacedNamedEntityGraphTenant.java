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
import java.util.stream.Stream;

import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.namedgraphs.model.ReplacedGraphOther;
import org.eclipse.persistence.jpa.namedgraphs.model.ReplacedGraphTenantRecord;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * With a table per tenant, an entity manager has its own copies of the named queries. They have to
 * use a graph replaced while the entity manager is open.
 */
@RunWith(EmfRunner.class)
public class TestReplacedNamedEntityGraphTenant {
    private static final List<String> TENANTS = List.of("A", "B");
    private static final List<String> QUERIES = List.of("Rng.tenant.member", "Rng.tenant.load", "Rng.tenant.fetch");

    @Emf(name = "replaced-named-graph-tenant", classes = {ReplacedGraphTenantRecord.class, ReplacedGraphOther.class},
            properties = {@Property(name = "jakarta.persistence.validation.mode", value = "NONE"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @Before
    public void setUp() {
        addGraph("tags");
        // The tables of a tenant are not generated.
        for (String tenant : TENANTS) {
            execute("CREATE TABLE JPA_RNG_TENANT_" + tenant + " (ID INTEGER NOT NULL PRIMARY KEY)");
            for (String attribute : List.of("TAG", "NOTE")) {
                execute("CREATE TABLE JPA_RNG_TENANT_" + attribute + "_" + tenant
                        + " (ReplacedGraphTenantRecord_ID INTEGER, " + attribute + "S VARCHAR(20))");
            }
            try (EntityManager manager = emf.createEntityManager(tenant(tenant))) {
                manager.getTransaction().begin();
                manager.persist(new ReplacedGraphTenantRecord(1, "tag", "note"));
                manager.getTransaction().commit();
            }
        }
    }

    @After
    public void tearDown() {
        for (String tenant : TENANTS) {
            for (String table : List.of("JPA_RNG_TENANT_TAG_", "JPA_RNG_TENANT_NOTE_", "JPA_RNG_TENANT_")) {
                execute("DROP TABLE " + table + tenant);
            }
        }
    }

    @Test
    public void openEntityManagersUseTheReplacedGraph() {
        try (EntityManager first = emf.createEntityManager(tenant("A"));
             EntityManager second = emf.createEntityManager(tenant("B"));
             EntityManager transaction = emf.createEntityManager(tenant("A"))) {
            transaction.getTransaction().begin();
            List<EntityManager> managers = List.of(first, second, transaction);
            // More than one replacement, and one that is followed by another before a query is created.
            for (String attribute : List.of("tags", "notes", "tags", "notes")) {
                addGraph(attribute.equals("tags") ? "notes" : "tags");
                addGraph(attribute);
                for (EntityManager manager : managers) {
                    for (String name : QUERIES) {
                        assertNamedQuery(manager, name, List.of(attribute));
                    }
                    assertNamedQuery(manager, "Rng.tenant.plain", List.of());
                }
            }
            transaction.getTransaction().rollback();
        }
    }

    @Test
    public void tenantSetAfterTheReplacementUsesTheReplacedGraph() {
        try (EntityManager manager = emf.createEntityManager()) {
            manager.getTransaction().begin();
            addGraph("notes");
            manager.setProperty("eclipselink.tenant-id", "A");
            for (String name : QUERIES) {
                assertNamedQuery(manager, name, List.of("notes"));
            }
            addGraph("tags");
            for (String name : QUERIES) {
                assertNamedQuery(manager, name, List.of("tags"));
            }
            manager.getTransaction().rollback();
        }
    }

    /** The query is replaced only when the graph was, and queries created before keep theirs. */
    @Test
    public void namedQueryIsReplacedOnce() {
        String name = "Rng.tenant.load";
        try (EntityManager manager = emf.createEntityManager(tenant("A"))) {
            manager.getTransaction().begin();
            TypedQuery<ReplacedGraphTenantRecord> before = manager.createNamedQuery(name, ReplacedGraphTenantRecord.class);
            DatabaseQuery first = shared(manager, name);
            manager.createNamedQuery(name);
            assertSame(first, shared(manager, name));
            addGraph("notes");
            manager.createNamedQuery(name);
            DatabaseQuery second = shared(manager, name);
            assertNotSame(first, second);
            manager.createNamedQuery(name);
            assertSame(second, shared(manager, name));
            assertEquals(List.of("tags"), loaded(manager, before.getSingleResult()));
            manager.getTransaction().rollback();
        }
    }

    /** Queries with the same graph share a cached result, queries with different graphs do not. */
    @Test
    public void cachedResultsBelongToTheGraph() {
        for (String name : List.of("Rng.tenant.cached.load", "Rng.tenant.cached.fetch")) {
            for (boolean oldFirst : new boolean[] {true, false}) {
                addGraph("tags");
                try (EntityManager manager = emf.createEntityManager(tenant("A"))) {
                    manager.getTransaction().begin();
                    TypedQuery<ReplacedGraphTenantRecord> before = cached(manager, name);
                    addGraph("notes");
                    TypedQuery<ReplacedGraphTenantRecord> after = cached(manager, name);
                    if (oldFirst) {
                        assertHasLoaded(manager, before, "tags");
                    }
                    ReplacedGraphTenantRecord current = assertHasLoaded(manager, after, "notes");
                    assertHasLoaded(manager, before, "tags");
                    assertSame(name, current, cached(manager, name).getSingleResult());
                    manager.getTransaction().rollback();
                }
            }
        }
    }

    /** The entity may have been loaded by another query too. */
    private static ReplacedGraphTenantRecord assertHasLoaded(EntityManager manager,
            TypedQuery<ReplacedGraphTenantRecord> query, String attribute) {
        ReplacedGraphTenantRecord row = query.getSingleResult();
        assertTrue(attribute, loaded(manager, row).contains(attribute));
        return row;
    }

    private static TypedQuery<ReplacedGraphTenantRecord> cached(EntityManager manager, String name) {
        TypedQuery<ReplacedGraphTenantRecord> query = manager.createNamedQuery(name, ReplacedGraphTenantRecord.class);
        return name.endsWith("fetch") ? query.setParameter("id", 1) : query;
    }

    /** The query that the named queries of the entity manager are created from. */
    private static DatabaseQuery shared(EntityManager manager, String name) {
        return manager.unwrap(JpaEntityManager.class).getUnitOfWork().getQuery(name);
    }

    private static Map<String, String> tenant(String id) {
        return Map.of("eclipselink.tenant-id", id);
    }

    private void execute(String sql) {
        emf.runInTransaction(manager -> manager.createNativeQuery(sql).executeUpdate());
    }

    private void addGraph(String attribute) {
        EntityGraph<ReplacedGraphTenantRecord> graph =
                emf.getMetamodel().entity(ReplacedGraphTenantRecord.class).createEntityGraph();
        graph.addAttributeNodes(attribute);
        emf.addNamedEntityGraph("Rng.tenant.graph", graph);
    }

    private void assertNamedQuery(EntityManager manager, String name, List<String> expected) {
        manager.clear();
        assertEquals(name, expected,
                loaded(manager, manager.createNamedQuery(name, ReplacedGraphTenantRecord.class).getSingleResult()));
    }

    /** Asks the session of the entity manager, because the mappings are initialized for each tenant. */
    private static List<String> loaded(EntityManager manager, ReplacedGraphTenantRecord row) {
        AbstractSession session = (AbstractSession) manager.unwrap(JpaEntityManager.class).getUnitOfWork();
        return Stream.of("tags", "notes").filter(each -> EntityManagerFactoryImpl.isLoaded(row, each, session)).toList();
    }
}
