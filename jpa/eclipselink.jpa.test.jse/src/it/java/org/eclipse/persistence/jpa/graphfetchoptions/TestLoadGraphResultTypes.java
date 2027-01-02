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
package org.eclipse.persistence.jpa.graphfetchoptions;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.persistence.Basic;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityHandler;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.NamedAttributeNode;
import jakarta.persistence.NamedEntityGraph;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.Query;
import jakarta.persistence.QueryHint;
import jakarta.persistence.Subgraph;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.Version;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.config.CacheUsage;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.config.QueryType;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.queries.LoadGroup;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** A load or fetch graph is applied to the selected objects of its type, other selected values are left alone. */
@RunWith(EmfRunner.class)
public class TestLoadGraphResultTypes {
    private static final Set<AccountId> ACCOUNTS = Set.of(new AccountId(11, 1), new AccountId(12, 1));

    @Emf(name = "load-graph-result-isolated", createTables = DDLGen.DROP_CREATE,
            classes = {TaxPayer.class, Business.class, Owner.class, AccountId.class},
            properties = {@Property(name = "jakarta.persistence.validation.mode", value = "NONE"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory isolatedEmf;

    @Emf(name = "load-graph-result-shared", createTables = DDLGen.DROP_CREATE,
            classes = {TaxPayer.class, Business.class, Owner.class, AccountId.class},
            properties = {@Property(name = "jakarta.persistence.validation.mode", value = "NONE"),
                    @Property(name = "eclipselink.cache.shared.default", value = "true")})
    private EntityManagerFactory sharedEmf;

    /** The kind of graph that the queries use. */
    private String graphHint = QueryHints.JPA_LOAD_GRAPH;

    /** Both factories use the same database, and the first use of a factory replaces the tables. */
    @Before
    public void seed() {
        isolatedEmf.runInTransaction(manager -> manager.find(Owner.class, 1));
        sharedEmf.runInTransaction(manager -> {
            if (manager.find(Owner.class, 1) == null) {
                Owner owner = new Owner();
                owner.id = 1;
                owner.tags.add("tag");
                manager.persist(owner);
                TaxPayer payer = new TaxPayer();
                payer.id = 1;
                payer.income = 100;
                payer.owner = owner;
                payer.bankAccounts.addAll(ACCOUNTS);
                manager.persist(payer);
                Business business = new Business();
                business.id = 2;
                business.income = 200;
                business.notes.add("note");
                business.bankAccounts.add(new AccountId(21, 2));
                manager.persist(business);
            }
        });
    }

    /** The query of issue 2586. */
    @Test
    public void joinedEmbeddables() {
        withHandlers(handler -> {
            assertSelectedAccounts(handler, select(handler, AccountId.class,
                    "SELECT b FROM LoadGraphTaxPayer t JOIN t.bankAccounts b WHERE t.id = 1"));
            assertSelectedAccounts(handler, select(handler, AccountId.class,
                    "SELECT t.bankAccounts FROM LoadGraphTaxPayer t WHERE t.id = 1"));
        });
    }

    @Test
    public void basicValues() {
        withHandlers(handler -> {
            assertEquals(List.of(100, 200), select(handler, Integer.class,
                    "SELECT t.income FROM LoadGraphTaxPayer t ORDER BY t.id"));
            assertEquals(List.of(11, 12), select(handler, Integer.class,
                    "SELECT b.accountNum FROM LoadGraphTaxPayer t JOIN t.bankAccounts b WHERE t.id = 1 ORDER BY b.accountNum"));
            List<Object[]> rows = select(handler, Object[].class,
                    "SELECT t.id, t.income FROM LoadGraphTaxPayer t ORDER BY t.id");
            assertEquals(List.of(List.of(1, 100), List.of(2, 200)), rows.stream().map(List::of).toList());
            assertEquals(Long.valueOf(2), handler.createQuery("SELECT COUNT(t) FROM LoadGraphTaxPayer t", Long.class)
                    .setHint(graphHint, accounts(handler)).getSingleResult());
        });
    }

    @Test
    public void entityNextToOtherValues() {
        withHandlers(handler -> {
            List<Object[]> rows = select(handler, Object[].class,
                    "SELECT t, b FROM LoadGraphTaxPayer t JOIN t.bankAccounts b WHERE t.id = 1");
            assertSelectedAccounts(handler, rows.stream().map(row -> row[1]).toList());
            rows.forEach(row -> assertAccounts(handler, (TaxPayer) row[0]));
        });
        withHandlers(handler -> {
            Object[] row = handler.createQuery("SELECT t.income, t FROM LoadGraphTaxPayer t WHERE t.id = 1", Object[].class)
                    .setHint(graphHint, accounts(handler)).getSingleResult();
            assertEquals(100, row[0]);
            assertAccounts(handler, (TaxPayer) row[1]);
        });
        withHandlers(handler -> {
            Object[] row = select(handler, Object[].class,
                    "SELECT t, o FROM LoadGraphTaxPayer t JOIN t.owner o WHERE t.id = 1").get(0);
            assertAccounts(handler, (TaxPayer) row[0]);
            assertEquals(1, ((Owner) row[1]).id);
        });
    }

    @Test
    public void entityInConstructorExpression() {
        withHandlers(handler -> {
            PayerRow row = select(handler, PayerRow.class, "SELECT NEW " + PayerRow.class.getName()
                    + "(t, t.income) FROM LoadGraphTaxPayer t WHERE t.id = 1").get(0);
            assertEquals(100, row.income);
            assertAccounts(handler, row.payer);
        });
    }

    @Test
    public void entityInMapEntry() {
        withHandlers(handler -> {
            Map.Entry<?, ?> entry = select(handler, Map.Entry.class,
                    "SELECT ENTRY(p) FROM LoadGraphOwner o JOIN o.payers p").get(0);
            assertEquals(1, entry.getKey());
            assertAccounts(handler, (TaxPayer) entry.getValue());
        });
        withHandlers(handler -> assertAccounts(handler, select(handler, TaxPayer.class,
                "SELECT VALUE(p) FROM LoadGraphOwner o JOIN o.payers p").get(0)));
    }

    /** An entity query, also answered from the cache. */
    @Test
    public void entityOnly() {
        withHandlers(handler -> {
            assertEquals(2, select(handler, TaxPayer.class, "SELECT t FROM LoadGraphTaxPayer t").size());
            assertAccounts(handler, handler.createQuery("SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1", TaxPayer.class)
                    .setHint(graphHint, accounts(handler)).getSingleResult());
        });
        withGraphHints(() -> {
            try (EntityManager manager = sharedEmf.createEntityManager()) {
                sharedEmf.getCache().evictAll();
                TaxPayer payer = manager.find(TaxPayer.class, 1);
                assertFalse(sharedEmf.getPersistenceUnitUtil().isLoaded(payer, "bankAccounts"));
                assertAccounts(manager, manager.createQuery("SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1", TaxPayer.class)
                        .setHint(graphHint, accounts(manager)).getSingleResult());
            }
        });
    }

    /** The graph is not rooted at the entity of the FROM clause. */
    @Test
    public void graphOfSelectedRelationship() {
        withHandlers(handler -> {
            EntityGraph<Owner> graph = handler.createEntityGraph(Owner.class);
            graph.addAttributeNodes("tags");
            Owner owner = handler.createQuery("SELECT t.owner FROM LoadGraphTaxPayer t WHERE t.id = 1", Owner.class)
                    .setHint(graphHint, graph).getSingleResult();
            assertOwner(handler, owner);
        });
        withHandlers(handler -> {
            EntityGraph<Owner> graph = handler.createEntityGraph(Owner.class);
            graph.addAttributeNodes("tags");
            assertOwner(handler, handler.createQuery("SELECT t.owner FROM LoadGraphTaxPayer t WHERE t.id = 1", graph)
                    .getSingleResult());
        });
    }

    @Test
    public void graphOfSuperclassOrSubclass() {
        withHandlers(handler -> {
            Object[] row = select(handler, Object[].class, "SELECT b, b.income FROM LoadGraphBusiness b").get(0);
            assertLoaded(handler, row[0], "bankAccounts");
            assertEquals(Set.of(new AccountId(21, 2)), ((Business) row[0]).bankAccounts);
        });
        withHandlers(handler -> {
            EntityGraph<TaxPayer> graph = accounts(handler);
            graph.addTreatedSubgraph(Business.class).addAttributeNodes("notes");
            List<Object[]> rows = handler.createQuery("SELECT t, t.income FROM LoadGraphTaxPayer t ORDER BY t.id", Object[].class)
                    .setHint(graphHint, graph).getResultList();
            assertAccounts(handler, (TaxPayer) rows.get(0)[0]);
            assertLoaded(handler, rows.get(1)[0], "bankAccounts");
            assertLoaded(handler, rows.get(1)[0], "notes");
            assertEquals(Set.of("note"), ((Business) rows.get(1)[0]).notes);
        });
        withHandlers(handler -> {
            EntityGraph<Business> graph = handler.createEntityGraph(Business.class);
            graph.addAttributeNodes("notes");
            List<Object[]> rows = handler.createQuery("SELECT t, t.income FROM LoadGraphTaxPayer t ORDER BY t.id", Object[].class)
                    .setHint(graphHint, graph).getResultList();
            assertEquals(1, ((TaxPayer) rows.get(0)[0]).id);
            assertLoaded(handler, rows.get(1)[0], "notes");
        });
    }

    /** A native load group has no type, it is for the entity of the query. */
    @Test
    public void nativeLoadGroup() {
        withHandlers(handler -> {
            assertEquals(List.of(100), handler.createQuery("SELECT t.income FROM LoadGraphTaxPayer t WHERE t.id = 1", Integer.class)
                    .setHint(QueryHints.LOAD_GROUP, nativeAccounts()).getResultList());
            List<Object[]> rows = handler.createQuery(
                    "SELECT t, b FROM LoadGraphTaxPayer t JOIN t.bankAccounts b WHERE t.id = 1", Object[].class)
                    .setHint(QueryHints.LOAD_GROUP, nativeAccounts()).getResultList();
            assertSelectedAccounts(handler, rows.stream().map(row -> row[1]).toList());
            assertAccounts(handler, (TaxPayer) rows.get(0)[0]);
        });
    }

    /** Queries of a transaction that has written build the objects directly from the rows. */
    @Test
    public void afterFlush() {
        withGraphHints(this::selectAfterFlush);
    }

    private void selectAfterFlush() {
        for (EntityManagerFactory factory : List.of(isolatedEmf, sharedEmf)) {
            factory.getCache().evictAll();
            try (EntityManager manager = factory.createEntityManager()) {
                manager.getTransaction().begin();
                try {
                    manager.createQuery("UPDATE LoadGraphTaxPayer t SET t.income = 101 WHERE t.id = 1").executeUpdate();
                    List<Object[]> rows = select(manager, Object[].class,
                            "SELECT t, b, t.income FROM LoadGraphTaxPayer t JOIN t.bankAccounts b WHERE t.id = 1");
                    assertSelectedAccounts(manager, rows.stream().map(row -> row[1]).toList());
                    assertEquals(101, rows.get(0)[2]);
                    assertAccounts(manager, (TaxPayer) rows.get(0)[0]);
                } finally {
                    manager.getTransaction().rollback();
                }
            }
        }
    }

    /** The first execution caches its result without a graph. */
    @Test
    public void cachedQueryResult() {
        for (String jpql : List.of("SELECT t.owner FROM LoadGraphTaxPayer t WHERE t.id = 1",
                "SELECT o FROM LoadGraphTaxPayer t JOIN t.owner o WHERE t.id = 1")) {
            assertCachedResult(jpql, Owner.class, "tags", false, owner -> owner);
        }
        assertCachedResult("SELECT VALUE(p) FROM LoadGraphOwner o JOIN o.payers p", TaxPayer.class, "bankAccounts", false,
                payer -> payer);
    }

    /** Only read-only queries can return these results from the cache. */
    @Test
    public void cachedQueryResultWithOtherValues() {
        assertCachedResult("SELECT t.income, t FROM LoadGraphTaxPayer t WHERE t.id = 1", Object[].class, "bankAccounts", true,
                row -> row[1]);
        assertCachedResult("SELECT ENTRY(p) FROM LoadGraphOwner o JOIN o.payers p", Map.Entry.class, "bankAccounts", true,
                Map.Entry::getValue);
        assertCachedResult("SELECT NEW " + PayerRow.class.getName() + "(t, t.income) FROM LoadGraphTaxPayer t WHERE t.id = 1",
                PayerRow.class, "bankAccounts", true, row -> row.payer);
        assertCachedResult("SELECT t.income, t FROM LoadGraphTaxPayer t WHERE t.id = 1", Tuple.class, "bankAccounts", true,
                row -> row.get(1));
        assertCachedResult("SELECT t.income FROM LoadGraphTaxPayer t WHERE t.id = 1", Integer.class, "bankAccounts", true,
                income -> null);
    }

    /** Unlike a JPQL query, a criteria query for tuples uses its cached result with a graph too. */
    @Test
    public void cachedCriteriaTuple() {
        withGraphHints(this::selectCachedCriteriaTuple);
    }

    private void selectCachedCriteriaTuple() {
        sharedEmf.getCache().evictAll();
        try (EntityManager manager = sharedEmf.createEntityManager()) {
            CriteriaBuilder builder = manager.getCriteriaBuilder();
            CriteriaQuery<Tuple> criteria = builder.createTupleQuery();
            Root<TaxPayer> payer = criteria.from(TaxPayer.class);
            criteria.multiselect(payer.get("income"), payer).where(builder.equal(payer.get("id"), 1));
            TypedQuery<Tuple> query = manager.createQuery(criteria).setHint(QueryHints.QUERY_RESULTS_CACHE, true)
                    .setHint(QueryHints.READ_ONLY, true);
            assertFalse(sharedEmf.getPersistenceUnitUtil().isLoaded(query.getSingleResult().get(1), "bankAccounts"));
            query.setHint(graphHint, accounts(manager));
            assertAccounts(manager, (TaxPayer) query.getSingleResult().get(1));
        }
    }

    /** A fetch graph only loads its attributes, the other ones follow their mapping. */
    @Test
    public void attributesOutsideFetchGraph() {
        graphHint = QueryHints.JPA_FETCH_GRAPH;
        for (EntityManagerFactory factory : List.of(isolatedEmf, sharedEmf)) {
            factory.getCache().evictAll();
            try (EntityManager manager = factory.createEntityManager()) {
                TaxPayer payer = (TaxPayer) select(manager, Object[].class,
                        "SELECT t, t.id FROM LoadGraphTaxPayer t WHERE t.id = 1").get(0)[0];
                assertAccounts(manager, payer);
                assertLoaded(manager, payer, "income");
                assertFalse(factory.getPersistenceUnitUtil().isLoaded(payer, "owner"));
            }
        }
    }

    /** An attribute that is removed from the graph has the option LAZY. */
    @Test
    public void lazyAttributeOfGraph() {
        withHandlers(handler -> {
            EntityGraph<TaxPayer> graph = accounts(handler);
            graph.removeAttributeNode("income");
            Object[] row = handler.createQuery("SELECT t, t.income FROM LoadGraphTaxPayer t WHERE t.id = 1", Object[].class)
                    .setHint(graphHint, graph).getSingleResult();
            assertAccounts(handler, (TaxPayer) row[0]);
            assertEquals(100, ((TaxPayer) row[0]).income);
            assertEquals(100, row[1]);
        });
    }

    /** Only the graphs are applied like this, a report query still refuses a native fetch group. */
    @Test
    public void nativeFetchGroup() {
        withGraphHints(() -> {
            try (EntityManager manager = sharedEmf.createEntityManager()) {
                FetchGroup group = new FetchGroup();
                group.addAttribute("income");
                String jpql = "SELECT t, t.id FROM LoadGraphTaxPayer t WHERE t.id = 1";
                assertRefused(manager.createQuery(jpql, Object[].class).setHint(QueryHints.FETCH_GROUP, group));
                assertRefused(manager.createQuery(jpql, Object[].class).setHint(QueryHints.FETCH_GROUP, group)
                        .setHint(graphHint, accounts(manager)));
                assertRefused(manager.createQuery(jpql, Object[].class).setHint(graphHint, accounts(manager))
                        .setHint(QueryHints.FETCH_GROUP, group));
            }
        });
    }

    /** A native fetch group that was set before the graphs is still refused, and so is an attribute that was added to one. */
    @Test
    public void nativeFetchGroupWithSeveralGraphs() {
        try (EntityManager manager = sharedEmf.createEntityManager()) {
            EntityGraph<TaxPayer> lazy = accounts(manager);
            lazy.removeAttributeNode("income");
            FetchGroup group = new FetchGroup();
            group.addAttribute("income");
            String jpql = "SELECT t, t.id FROM LoadGraphTaxPayer t WHERE t.id = 1";
            for (String second : List.of(QueryHints.JPA_FETCH_GRAPH, QueryHints.JPA_LOAD_GRAPH)) {
                assertRefused(manager.createQuery(jpql, Object[].class).setHint(QueryHints.FETCH_GROUP, group)
                        .setHint(QueryHints.JPA_FETCH_GRAPH, accounts(manager)).setHint(second, lazy));
                assertRefused(manager.createQuery(jpql, Object[].class).setHint(QueryHints.FETCH_GROUP_NAME, "unknown")
                        .setHint(QueryHints.JPA_FETCH_GRAPH, accounts(manager)).setHint(second, lazy));
            }
            assertRefused(manager.createQuery(jpql, Object[].class).setHint(QueryHints.JPA_LOAD_GRAPH, lazy)
                    .setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, "owner").setHint(QueryHints.JPA_FETCH_GRAPH, null));
        }
        try (EntityManager manager = isolatedEmf.createEntityManager()) {
            // A load graph that excludes nothing leaves no fetch group.
            FetchGroup group = new FetchGroup();
            group.addAttribute("income");
            Object[] row = manager.createQuery("SELECT t, t.id FROM LoadGraphTaxPayer t WHERE t.id = 1", Object[].class)
                    .setHint(QueryHints.FETCH_GROUP, group).setHint(QueryHints.JPA_FETCH_GRAPH, accounts(manager))
                    .setHint(QueryHints.JPA_LOAD_GRAPH, accounts(manager)).getSingleResult();
            assertAccounts(manager, (TaxPayer) row[0]);
        }
        try (EntityManager manager = isolatedEmf.createEntityManager()) {
            // The graphs replace the native fetch group of a query for entities.
            EntityGraph<TaxPayer> lazy = accounts(manager);
            lazy.removeAttributeNode("income");
            FetchGroup group = new FetchGroup();
            group.addAttribute("income");
            TaxPayer payer = (TaxPayer) manager.createQuery("SELECT t.id FROM LoadGraphTaxPayer t WHERE t.id = 1")
                    .setHint(QueryHints.FETCH_GROUP, group).setHint(QueryHints.JPA_FETCH_GRAPH, accounts(manager))
                    .setHint(QueryHints.JPA_LOAD_GRAPH, lazy).setHint(QueryHints.QUERY_TYPE, QueryType.ReadAll)
                    .getSingleResult();
            assertAccounts(manager, payer);
            assertFalse(isolatedEmf.getPersistenceUnitUtil().isLoaded(payer, "income"));
        }
    }

    /** A hint that is refused leaves the graph and the other groups of the query as they were. */
    @Test
    public void refusedHint() {
        Map<String, Object> refused = Map.of(QueryHints.JPA_FETCH_GRAPH, "unknown", QueryHints.JPA_LOAD_GRAPH, "unknown",
                QueryHints.FETCH_GROUP_LOAD, "unknown", QueryHints.FETCH_GROUP_DEFAULT, "unknown",
                QueryHints.FETCH_GROUP, "unknown", QueryHints.FETCH_GROUP_NAME, 1, QueryHints.FETCH_GROUP_ATTRIBUTE, 1);
        withGraphHints(() -> refused.forEach((hint, value) -> {
            try (EntityManager manager = isolatedEmf.createEntityManager()) {
                TypedQuery<Object[]> query = manager.createQuery(
                        "SELECT t, t.id FROM LoadGraphTaxPayer t WHERE t.id = 1", Object[].class)
                        .setHint(graphHint, accounts(manager)).setHint(QueryHints.LOAD_GROUP_ATTRIBUTE, "owner");
                assertThrows(hint, RuntimeException.class, () -> query.setHint(hint, value));
                TaxPayer payer = (TaxPayer) query.getSingleResult()[0];
                assertAccounts(manager, payer);
                assertLoaded(manager, payer, "owner");
            }
        }));
    }

    /** A load graph with a LAZY attribute, a native load group and the hints that take them away again. */
    @Test
    public void lazyLoadGraphWithOtherGroups() {
        LoadGroup group = new LoadGroup();
        group.addAttribute("owner");
        PersistenceUnitUtil util = isolatedEmf.getPersistenceUnitUtil();
        try (EntityManager manager = isolatedEmf.createEntityManager()) {
            EntityGraph<TaxPayer> lazy = accounts(manager);
            lazy.removeAttributeNode("income");
            // There is no fetch graph to remove.
            Query query = manager.createQuery("SELECT t, t.id FROM LoadGraphTaxPayer t WHERE t.id = 1")
                    .setHint(QueryHints.JPA_LOAD_GRAPH, lazy).setHint(QueryHints.LOAD_GROUP, group)
                    .setHint(QueryHints.JPA_FETCH_GRAPH, null);
            TaxPayer payer = (TaxPayer) ((Object[]) query.getSingleResult())[0];
            assertLoaded(manager, payer, "owner");
            assertLoaded(manager, payer, "income");

            // The excluded attribute goes with the graph.
            manager.clear();
            payer = (TaxPayer) manager.createQuery("SELECT t.id FROM LoadGraphTaxPayer t WHERE t.id = 1")
                    .setHint(QueryHints.JPA_LOAD_GRAPH, lazy).setHint(QueryHints.JPA_LOAD_GRAPH, null)
                    .setHint(QueryHints.QUERY_TYPE, QueryType.ReadAll).getSingleResult();
            assertLoaded(manager, payer, "income");
            assertFalse(util.isLoaded(payer, "bankAccounts"));

            // The native load group takes the place of the one of the graph.
            manager.clear();
            query = manager.createQuery("SELECT t.id FROM LoadGraphTaxPayer t WHERE t.id = 1")
                    .setHint(QueryHints.JPA_LOAD_GRAPH, lazy).setHint(QueryHints.LOAD_GROUP, group)
                    .setHint(QueryHints.QUERY_TYPE, QueryType.ReadAll);
            payer = (TaxPayer) query.getSingleResult();
            assertLoaded(manager, payer, "owner");
            assertFalse(util.isLoaded(payer, "bankAccounts"));
            manager.clear();
            assertLoaded(manager, query.setHint(QueryHints.JPA_LOAD_GRAPH, null).getSingleResult(), "owner");
        }
    }

    /** One query object with different graphs. */
    @Test
    public void changedGraph() {
        try (EntityManager manager = sharedEmf.createEntityManager()) {
            TypedQuery<Object[]> query = manager.createQuery(
                    "SELECT t, t.id FROM LoadGraphTaxPayer t WHERE t.id = 1", Object[].class);
            assertSelected(false, manager, query);
            assertSelected(true, manager, query.setHint(QueryHints.JPA_FETCH_GRAPH, accounts(manager)));
            // There is no load graph to remove.
            assertSelected(true, manager, query.setHint(QueryHints.JPA_LOAD_GRAPH, null));
            assertSelected(false, manager, query.setHint(QueryHints.JPA_FETCH_GRAPH, null));
            assertSelected(true, manager, query.setHint(QueryHints.JPA_LOAD_GRAPH, accounts(manager)));
            assertSelected(true, manager, query.setHint(QueryHints.JPA_FETCH_GRAPH, null));
            // The last graph is the one that counts.
            assertSelected(false, manager, query.setHint(QueryHints.JPA_FETCH_GRAPH, manager.createEntityGraph(TaxPayer.class)));
            assertSelected(true, manager, query.setHint(QueryHints.JPA_LOAD_GRAPH, accounts(manager)));
            assertSelected(false, manager, query.setHint(QueryHints.JPA_LOAD_GRAPH, null));
        }
    }

    /** The result class of a named query can turn a query for entities into a report query. */
    @Test
    public void namedQueryWithResultClass() {
        withHandlers(handler -> {
            EntityManagerFactory factory = handler.getEntityManagerFactory();
            try (EntityManager manager = factory.createEntityManager()) {
                factory.addNamedQuery("LoadGraphTaxPayer.entity", manager.createQuery(
                        "SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1").setHint(graphHint, accounts(manager)));
                factory.addNamedQuery("LoadGraphTaxPayer.values", manager.createQuery(
                        "SELECT t, t.income FROM LoadGraphTaxPayer t WHERE t.id = 1").setHint(graphHint, accounts(manager)));
            }
            for (String name : List.of("LoadGraphTaxPayer.values", "LoadGraphTaxPayer.entity")) {
                factory.getCache().evictAll();
                assertAccounts(handler, (TaxPayer) handler.createNamedQuery(name, Tuple.class).getSingleResult().get(0));
            }
        });
        withHandlers(handler -> assertAccounts(handler, (TaxPayer) handler.createNamedQuery(
                "LoadGraphTaxPayer.entity", Object[].class).getSingleResult()[0]));
        withHandlers(handler -> assertAccounts(handler, handler.createNamedQuery(
                "LoadGraphTaxPayer.entity", TaxPayer.class).getSingleResult()));
    }

    /** A query for entities with a result class that holds the entity, its graph is set in different ways. */
    @Test
    public void resultClassOfEntityQuery() {
        String jpql = "SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1";
        for (boolean lazy : List.of(false, true)) {
            withHandlers(handler -> {
                EntityManagerFactory factory = handler.getEntityManagerFactory();
                EntityGraph<TaxPayer> graph = accounts(handler);
                if (lazy) {
                    graph.removeAttributeNode("income");
                }
                try (EntityManager manager = factory.createEntityManager()) {
                    factory.addNamedQuery("LoadGraphTaxPayer.added", manager.createQuery(jpql).setHint(graphHint, graph));
                }
                assertHolders(handler, type -> handler.createNamedQuery("LoadGraphTaxPayer.added", type));
                assertHolders(handler, type -> handler.createQuery(jpql, type).setHint(graphHint, graph));
            });
        }
        withHandlers(handler -> assertHolders(handler, type -> handler.createNamedQuery(
                graphHint.equals(QueryHints.JPA_FETCH_GRAPH) ? "LoadGraphTaxPayer.fetch" : "LoadGraphTaxPayer.load", type)));
    }

    /** A native load group of an entity query is loaded in addition to its fetch graph, also with a result class. */
    @Test
    public void resultClassWithLoadGroup() {
        graphHint = QueryHints.JPA_FETCH_GRAPH;
        for (boolean graphFirst : List.of(false, true)) {
            for (String hint : List.of(QueryHints.LOAD_GROUP, QueryHints.LOAD_GROUP_ATTRIBUTE)) {
                LoadGroup group = new LoadGroup();
                group.addAttribute("owner");
                Object value = hint.equals(QueryHints.LOAD_GROUP) ? group : "owner";
                runWithHandlers(handler -> {
                    addNamedQuery(handler, "LoadGraphTaxPayer.both", "SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1",
                            accounts(handler), hint, value, graphFirst);
                    // The second query is not changed by the first one.
                    for (int creation = 0; creation < 2; creation++) {
                        assertHolders(handler, type -> handler.createNamedQuery("LoadGraphTaxPayer.both", type),
                                payer -> assertLoaded(handler, payer, "owner"));
                    }
                    reset(handler);
                    TaxPayer payer = handler.createNamedQuery("LoadGraphTaxPayer.both", TaxPayer.class).getSingleResult();
                    assertLoaded(handler, payer, "owner");
                });
                assertEquals(Set.of("owner"), group.getAttributeNames());
            }
        }
    }

    /** The fetch graph and the native load group have nested groups for the same attribute. */
    @Test
    public void resultClassWithNestedLoadGroup() {
        graphHint = QueryHints.JPA_FETCH_GRAPH;
        for (boolean graphFirst : List.of(false, true)) {
            for (String hint : List.of(QueryHints.LOAD_GROUP, QueryHints.LOAD_GROUP_ATTRIBUTE)) {
                LoadGroup group = new LoadGroup();
                group.addAttribute("owner.tags");
                Object value = hint.equals(QueryHints.LOAD_GROUP) ? group : "owner.tags";
                runWithHandlers(handler -> {
                    EntityGraph<TaxPayer> graph = accounts(handler);
                    graph.addSubgraph("owner").addAttributeNodes("payers");
                    addNamedQuery(handler, "LoadGraphTaxPayer.nested", "SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1",
                            graph, hint, value, graphFirst);
                    for (int creation = 0; creation < 2; creation++) {
                        assertHolders(handler, type -> handler.createNamedQuery("LoadGraphTaxPayer.nested", type), payer -> {
                            assertOwner(handler, payer.owner);
                            assertLoaded(handler, payer.owner, "payers");
                            assertEquals(Set.of(1), payer.owner.payers.keySet());
                        });
                    }
                });
                assertEquals(Set.of("tags"), group.getGroup("owner").getAttributeNames());
            }
        }
    }

    /** Only the fetch graph has a nested group for the attribute, it stays. */
    @Test
    public void resultClassWithLoadGroupAndSubgraph() {
        graphHint = QueryHints.JPA_FETCH_GRAPH;
        runWithHandlers(handler -> {
            EntityGraph<TaxPayer> graph = accounts(handler);
            graph.addSubgraph("owner").addAttributeNodes("payers");
            addNamedQuery(handler, "LoadGraphTaxPayer.subgraph", "SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1",
                    graph, QueryHints.LOAD_GROUP_ATTRIBUTE, "owner", true);
            assertHolders(handler, type -> handler.createNamedQuery("LoadGraphTaxPayer.subgraph", type),
                    payer -> assertLoaded(handler, payer.owner, "payers"));
        });
    }

    /** The fetch graph has groups for a subclass, the native load group is for all objects. */
    @Test
    public void resultClassWithLoadGroupAndSubclassGraph() {
        try (EntityManager manager = isolatedEmf.createEntityManager()) {
            EntityGraph<TaxPayer> graph = manager.createEntityGraph(TaxPayer.class);
            graph.addTreatedSubgraph(Business.class).addAttributeNodes("notes");
            Subgraph<Owner> ownerGraph = graph.addSubgraph("owner");
            ownerGraph.addSubgraph("payers").addAttributeNodes("version");
            ownerGraph.addSubgraph("payers", Business.class).addAttributeNodes("notes");
            LoadGroup group = new LoadGroup();
            group.addAttributes(List.of("bankAccounts", "owner.payers.bankAccounts"));
            manager.getTransaction().begin();
            try {
                manager.createQuery("UPDATE LoadGraphTaxPayer t SET t.owner = :owner")
                        .setParameter("owner", manager.getReference(Owner.class, 1)).executeUpdate();
                for (int id : List.of(1, 2)) {
                    String name = "LoadGraphTaxPayer.subclass" + id;
                    addNamedQuery(manager, name, "SELECT t FROM LoadGraphTaxPayer t WHERE t.id = " + id,
                            graph, QueryHints.LOAD_GROUP, group, true);
                    manager.clear();
                    TaxPayer payer = (TaxPayer) manager.createNamedQuery(name, Tuple.class).getSingleResult().get(0);
                    assertLoaded(manager, payer, "bankAccounts");
                    assertEquals(Set.of(1, 2), payer.owner.payers.keySet());
                    assertLoaded(manager, payer.owner.payers.get(1), "bankAccounts");
                    assertLoaded(manager, payer.owner.payers.get(2), "bankAccounts");
                    assertLoaded(manager, payer.owner.payers.get(2), "notes");
                }
                // Only the group for the subclass can load its attribute.
                EntityGraph<TaxPayer> businesses = manager.createEntityGraph(TaxPayer.class);
                businesses.addTreatedSubgraph(Business.class).addAttributeNodes("notes");
                addNamedQuery(manager, "LoadGraphTaxPayer.business", "SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 2",
                        businesses, QueryHints.LOAD_GROUP, nativeAccounts(), true);
                manager.clear();
                Object business = manager.createNamedQuery("LoadGraphTaxPayer.business", Tuple.class).getSingleResult().get(0);
                assertLoaded(manager, business, "bankAccounts");
                assertLoaded(manager, business, "notes");
            } finally {
                manager.getTransaction().rollback();
            }
        }
    }

    /** An attribute that one use adds to the load group is not there for the next one. */
    @Test
    public void namedQueryWithAddedLoadAttribute() {
        try (EntityManager manager = isolatedEmf.createEntityManager()) {
            EntityGraph<TaxPayer> graph = accounts(manager);
            graph.addAttributeNodes("owner");
            addNamedQuery(manager, "LoadGraphTaxPayer.attribute", "SELECT t, t.id FROM LoadGraphTaxPayer t WHERE t.id = 1",
                    graph, QueryHints.LOAD_GROUP_ATTRIBUTE, "owner", true);
            Object[] row = (Object[]) manager.createNamedQuery("LoadGraphTaxPayer.attribute")
                    .setHint(QueryHints.LOAD_GROUP_ATTRIBUTE, "income").getSingleResult();
            assertLoaded(manager, row[0], "owner");
            manager.clear();
            TaxPayer payer = (TaxPayer) manager.createNamedQuery("LoadGraphTaxPayer.attribute")
                    .setHint(QueryHints.QUERY_TYPE, QueryType.ReadAll).getSingleResult();
            assertLoaded(manager, payer, "owner");
            assertFalse(isolatedEmf.getPersistenceUnitUtil().isLoaded(payer, "income"));
        }
    }

    private static void addNamedQuery(EntityHandler handler, String name, String jpql, EntityGraph<?> graph, String hint, Object value,
            boolean graphFirst) {
        EntityManagerFactory factory = handler.getEntityManagerFactory();
        try (EntityManager manager = factory.createEntityManager()) {
            Query query = manager.createQuery(jpql);
            if (graphFirst) {
                query.setHint(QueryHints.JPA_FETCH_GRAPH, graph).setHint(hint, value);
            } else {
                query.setHint(hint, value).setHint(QueryHints.JPA_FETCH_GRAPH, graph);
            }
            factory.addNamedQuery(name, query);
        }
    }

    private static void reset(EntityHandler handler) {
        handler.getEntityManagerFactory().getCache().evictAll();
        if (handler instanceof EntityManager manager) {
            manager.clear();
        }
    }

    private static void assertHolders(EntityHandler handler, Function<Class<?>, TypedQuery<?>> queries) {
        assertHolders(handler, queries, payer -> { });
    }

    private static void assertHolders(EntityHandler handler, Function<Class<?>, TypedQuery<?>> queries,
            Consumer<TaxPayer> check) {
        for (Class<?> type : List.of(Tuple.class, Object[].class, PayerHolder.class)) {
            reset(handler);
            Object result = queries.apply(type).getSingleResult();
            assertTrue(type.getName(), type.isInstance(result));
            Object payer = result instanceof Tuple tuple ? tuple.get(0)
                    : result instanceof PayerHolder holder ? holder.payer() : ((Object[]) result)[0];
            assertAccounts(handler, (TaxPayer) payer);
            // The query reads whole objects.
            assertEquals(100, ((TaxPayer) payer).income);
            check.accept((TaxPayer) payer);
        }
    }

    /** The hint makes a new query from the one with the graph. */
    @Test
    public void queryTypeHint() {
        withHandlers(handler -> {
            EntityGraph<TaxPayer> graph = accounts(handler);
            graph.removeAttributeNode("income");
            Map<?, ?> row = (Map<?, ?>) handler.createQuery("SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1")
                    .setHint(graphHint, graph).setHint(QueryHints.QUERY_TYPE, QueryType.Report).getSingleResult();
            TaxPayer payer = (TaxPayer) row.get("root");
            assertAccounts(handler, payer);
            assertEquals(100, payer.income);
        });
    }

    /** A query that the hint turns into one for entities has the graph as if it was set there. */
    @Test
    public void queryTypeHintForEntities() {
        for (String jpql : List.of("SELECT t.id FROM LoadGraphTaxPayer t WHERE t.id = 1",
                "SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1")) {
            for (String type : List.of(QueryType.ReadAll, QueryType.ReadObject)) {
                withGraphHints(() -> selectWithTypeOfEntities(jpql, type));
            }
        }
    }

    private void selectWithTypeOfEntities(String jpql, String type) {
        boolean fetchGraph = graphHint.equals(QueryHints.JPA_FETCH_GRAPH);
        try (EntityManager manager = isolatedEmf.createEntityManager()) {
            EntityGraph<TaxPayer> graph = accounts(manager);
            graph.removeAttributeNode("income");
            Query query = manager.createQuery(jpql).setHint(graphHint, graph);
            if (!jpql.contains("t.id FROM")) {
                query.setHint(QueryHints.QUERY_TYPE, QueryType.Report);
            }
            // The query has its own copy of the graph.
            graph.removeAttributeNode("bankAccounts");
            graph.addAttributeNodes("income");
            query.setHint(QueryHints.QUERY_TYPE, type);
            TaxPayer payer = (TaxPayer) query.getSingleResult();
            PersistenceUnitUtil util = isolatedEmf.getPersistenceUnitUtil();
            assertAccounts(manager, payer);
            assertFalse(util.isLoaded(payer, "income"));

            manager.clear();
            payer = (TaxPayer) query.setHint(graphHint, null).getSingleResult();
            assertFalse(util.isLoaded(payer, "bankAccounts"));
            assertLoaded(manager, payer, "income");

            // A native fetch group that is set later replaces a fetch graph.
            FetchGroup group = new FetchGroup();
            group.addAttribute("version");
            manager.clear();
            payer = (TaxPayer) manager.createQuery("SELECT t.id FROM LoadGraphTaxPayer t WHERE t.id = 1")
                    .setHint(graphHint, accounts(manager)).setHint(QueryHints.FETCH_GROUP, group)
                    .setHint(QueryHints.QUERY_TYPE, type).getSingleResult();
            assertTrue(util.isLoaded(payer, "version"));
            assertEquals(!fetchGraph, util.isLoaded(payer, "bankAccounts"));

            // The hint for the cache makes a query for entities too.
            manager.clear();
            payer = (TaxPayer) manager.createQuery("SELECT t.id FROM LoadGraphTaxPayer t WHERE t.id = 1")
                    .setHint(graphHint, accounts(manager))
                    .setHint(QueryHints.CACHE_USAGE, CacheUsage.CheckCacheThenDatabase).getSingleResult();
            assertAccounts(manager, payer);
            assertEquals(!fetchGraph, util.isLoaded(payer, "income"));

            manager.clear();
            payer = (TaxPayer) manager.createQuery("SELECT t.id FROM LoadGraphTaxPayer t WHERE t.id = 1")
                    .setHint(graphHint, accounts(manager)).setHint(QueryHints.LOAD_GROUP_ATTRIBUTE, "owner")
                    .setHint(QueryHints.QUERY_TYPE, type).getSingleResult();
            assertLoaded(manager, payer, "owner");
        }
    }

    /** A query made from a named one can change its type and its groups, the named query stays as it is. */
    @Test
    public void namedQueryWithChangedType() {
        try (EntityManager manager = isolatedEmf.createEntityManager()) {
            isolatedEmf.addNamedQuery("LoadGraphTaxPayer.type", manager.createQuery("SELECT t.id FROM LoadGraphTaxPayer t WHERE t.id = 1")
                    .setHint(QueryHints.JPA_FETCH_GRAPH, accounts(manager)));
            for (String attribute : List.of("income", "version")) {
                manager.clear();
                TaxPayer payer = (TaxPayer) manager.createNamedQuery("LoadGraphTaxPayer.type")
                        .setHint(QueryHints.QUERY_TYPE, QueryType.ReadAll)
                        .setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, attribute).getSingleResult();
                assertAccounts(manager, payer);
                assertEquals(attribute.equals("income"), isolatedEmf.getPersistenceUnitUtil().isLoaded(payer, "income"));
            }
        }
    }

    /** The named query has its own copy of the graph, with the attributes that other hints added. */
    @Test
    public void namedQueryWithChangedGraph() {
        withHandlers(handler -> {
            EntityManagerFactory factory = handler.getEntityManagerFactory();
            EntityGraph<TaxPayer> graph = accounts(handler);
            try (EntityManager manager = factory.createEntityManager()) {
                Query query = manager.createQuery("SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1").setHint(graphHint, graph);
                if (graphHint.equals(QueryHints.JPA_FETCH_GRAPH)) {
                    query.setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, "owner");
                } else {
                    query.setHint(QueryHints.LOAD_GROUP_ATTRIBUTE, "owner");
                }
                factory.addNamedQuery("LoadGraphTaxPayer.changed", query);
            }
            graph.removeAttributeNode("bankAccounts");
            TaxPayer payer = (TaxPayer) handler.createNamedQuery("LoadGraphTaxPayer.changed", Tuple.class)
                    .getSingleResult().get(0);
            assertAccounts(handler, payer);
            assertLoaded(handler, payer, "owner");
        });
    }

    private static void assertSelected(boolean loaded, EntityManager manager, TypedQuery<Object[]> query) {
        manager.clear();
        manager.getEntityManagerFactory().getCache().evictAll();
        Object payer = query.getSingleResult()[0];
        assertEquals(loaded, manager.getEntityManagerFactory().getPersistenceUnitUtil().isLoaded(payer, "bankAccounts"));
    }

    private static void assertRefused(TypedQuery<?> query) {
        PersistenceException exception = assertThrows(PersistenceException.class, query::getResultList);
        assertEquals(QueryException.FETCH_GROUP_NOT_SUPPORT_ON_REPORT_QUERY,
                ((QueryException) exception.getCause()).getErrorCode());
    }

    private <T> void assertCachedResult(String jpql, Class<T> type, String attribute, boolean readOnly,
            Function<T, Object> selected) {
        withGraphHints(() -> selectCachedResult(jpql, type, attribute, readOnly, selected));
    }

    private <T> void selectCachedResult(String jpql, Class<T> type, String attribute, boolean readOnly,
            Function<T, Object> selected) {
        for (EntityManagerFactory factory : List.of(isolatedEmf, sharedEmf)) {
            // A native group has no type, it is for the entity of the query.
            for (boolean nativeGroup : List.of(false, jpql.contains("FROM LoadGraphTaxPayer") && !type.equals(Owner.class))) {
                factory.getCache().evictAll();
                try (EntityManager manager = factory.createEntityManager()) {
                    TypedQuery<T> query = manager.createQuery(jpql, type).setHint(QueryHints.QUERY_RESULTS_CACHE, true)
                            .setHint(QueryHints.READ_ONLY, readOnly);
                    Object entity = selected.apply(query.getSingleResult());
                    if (entity != null) {
                        assertFalse(jpql, factory.getPersistenceUnitUtil().isLoaded(entity, attribute));
                    }
                    if (nativeGroup) {
                        query.setHint(QueryHints.LOAD_GROUP, nativeAccounts());
                    } else {
                        Class<?> graphType = entity instanceof Owner ? Owner.class : TaxPayer.class;
                        EntityGraph<?> graph = manager.createEntityGraph(graphType);
                        graph.addAttributeNodes(attribute);
                        query.setHint(graphHint, graph);
                    }
                    for (int execution = 0; execution < 2; execution++) {
                        entity = selected.apply(query.getSingleResult());
                        if (entity != null) {
                            assertLoaded(manager, entity, attribute);
                        }
                    }
                }
            }
        }
    }

    private void withGraphHints(Runnable test) {
        for (String hint : List.of(QueryHints.JPA_LOAD_GRAPH, QueryHints.JPA_FETCH_GRAPH)) {
            graphHint = hint;
            test.run();
        }
    }

    private void withHandlers(Consumer<EntityHandler> test) {
        withGraphHints(() -> runWithHandlers(test));
    }

    private void runWithHandlers(Consumer<EntityHandler> test) {
        for (EntityManagerFactory factory : List.of(isolatedEmf, sharedEmf)) {
            factory.getCache().evictAll();
            try (EntityManager manager = factory.createEntityManager()) {
                test.accept(manager);
            }
            factory.getCache().evictAll();
            try (EntityAgent agent = factory.createEntityAgent()) {
                test.accept(agent);
            }
        }
    }

    private <T> List<T> select(EntityHandler handler, Class<T> type, String jpql) {
        return handler.createQuery(jpql, type).setHint(graphHint, accounts(handler)).getResultList();
    }

    private static EntityGraph<TaxPayer> accounts(EntityHandler handler) {
        EntityGraph<TaxPayer> graph = handler.createEntityGraph(TaxPayer.class);
        graph.addAttributeNodes("bankAccounts");
        return graph;
    }

    private static LoadGroup nativeAccounts() {
        LoadGroup group = new LoadGroup();
        group.addAttribute("bankAccounts");
        return group;
    }

    private static void assertSelectedAccounts(EntityHandler handler, List<?> accounts) {
        assertEquals(2, accounts.size());
        // An agent returns the embeddables of a collection without their values, with or without a graph.
        if (handler instanceof EntityManager) {
            assertEquals(ACCOUNTS, Set.copyOf(accounts));
        }
    }

    private static void assertAccounts(EntityHandler handler, TaxPayer payer) {
        assertEquals(1, payer.id);
        assertLoaded(handler, payer, "bankAccounts");
        assertEquals(ACCOUNTS, payer.bankAccounts);
    }

    private static void assertOwner(EntityHandler handler, Owner owner) {
        assertEquals(1, owner.id);
        assertLoaded(handler, owner, "tags");
        assertEquals(Set.of("tag"), owner.tags);
    }

    private static void assertLoaded(EntityHandler handler, Object entity, String attribute) {
        assertTrue(attribute, handler.getEntityManagerFactory().getPersistenceUnitUtil().isLoaded(entity, attribute));
    }

    public static class PayerRow {
        private final TaxPayer payer;
        private final int income;

        public PayerRow(TaxPayer payer, int income) {
            this.payer = payer;
            this.income = income;
        }
    }

    public record PayerHolder(TaxPayer payer) {
    }

    @Entity(name = "LoadGraphTaxPayer")
    @Table(name = "JPA_LOAD_GRAPH_PAYER")
    @NamedEntityGraph(name = "LoadGraphTaxPayer.accounts", attributeNodes = @NamedAttributeNode("bankAccounts"))
    @NamedQuery(name = "LoadGraphTaxPayer.load", query = "SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1",
            hints = @QueryHint(name = QueryHints.JPA_LOAD_GRAPH, value = "LoadGraphTaxPayer.accounts"))
    @NamedQuery(name = "LoadGraphTaxPayer.fetch", query = "SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1",
            hints = @QueryHint(name = QueryHints.JPA_FETCH_GRAPH, value = "LoadGraphTaxPayer.accounts"))
    public static class TaxPayer {
        @Id
        protected int id;
        @Basic
        protected int income;
        @Version
        protected int version;
        @ManyToOne(fetch = FetchType.LAZY)
        protected Owner owner;
        @ElementCollection
        @CollectionTable(name = "JPA_LOAD_GRAPH_ACCOUNT")
        protected Set<AccountId> bankAccounts = new HashSet<>();
    }

    @Entity(name = "LoadGraphBusiness")
    public static class Business extends TaxPayer {
        @ElementCollection
        @CollectionTable(name = "JPA_LOAD_GRAPH_NOTE")
        private Set<String> notes = new HashSet<>();
    }

    @Entity(name = "LoadGraphOwner")
    @Table(name = "JPA_LOAD_GRAPH_OWNER")
    public static class Owner {
        @Id
        private int id;
        @ElementCollection
        @CollectionTable(name = "JPA_LOAD_GRAPH_TAG")
        private Set<String> tags = new HashSet<>();
        @OneToMany(mappedBy = "owner")
        @MapKey(name = "id")
        private Map<Integer, TaxPayer> payers = new HashMap<>();
    }

    @Embeddable
    public static class AccountId {
        private int accountNum;
        private int routingNum;

        public AccountId() {
        }

        AccountId(int accountNum, int routingNum) {
            this.accountNum = accountNum;
            this.routingNum = routingNum;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof AccountId account && accountNum == account.accountNum && routingNum == account.routingNum;
        }

        @Override
        public int hashCode() {
            return Objects.hash(accountNum, routingNum);
        }
    }
}
