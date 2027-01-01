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
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.queries.LoadGroup;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** A load graph is applied to the selected objects of its type, other selected values are left alone. */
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
                    .setHint(QueryHints.JPA_LOAD_GRAPH, accounts(handler)).getSingleResult());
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
                    .setHint(QueryHints.JPA_LOAD_GRAPH, accounts(handler)).getSingleResult();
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
                    .setHint(QueryHints.JPA_LOAD_GRAPH, accounts(handler)).getSingleResult());
        });
        try (EntityManager manager = sharedEmf.createEntityManager()) {
            sharedEmf.getCache().evictAll();
            TaxPayer payer = manager.find(TaxPayer.class, 1);
            assertFalse(sharedEmf.getPersistenceUnitUtil().isLoaded(payer, "bankAccounts"));
            assertAccounts(manager, manager.createQuery("SELECT t FROM LoadGraphTaxPayer t WHERE t.id = 1", TaxPayer.class)
                    .setHint(QueryHints.JPA_LOAD_GRAPH, accounts(manager)).getSingleResult());
        }
    }

    /** The graph is not rooted at the entity of the FROM clause. */
    @Test
    public void graphOfSelectedRelationship() {
        withHandlers(handler -> {
            EntityGraph<Owner> graph = handler.createEntityGraph(Owner.class);
            graph.addAttributeNodes("tags");
            Owner owner = handler.createQuery("SELECT t.owner FROM LoadGraphTaxPayer t WHERE t.id = 1", Owner.class)
                    .setHint(QueryHints.JPA_LOAD_GRAPH, graph).getSingleResult();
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
                    .setHint(QueryHints.JPA_LOAD_GRAPH, graph).getResultList();
            assertAccounts(handler, (TaxPayer) rows.get(0)[0]);
            assertLoaded(handler, rows.get(1)[0], "bankAccounts");
            assertLoaded(handler, rows.get(1)[0], "notes");
            assertEquals(Set.of("note"), ((Business) rows.get(1)[0]).notes);
        });
        withHandlers(handler -> {
            EntityGraph<Business> graph = handler.createEntityGraph(Business.class);
            graph.addAttributeNodes("notes");
            List<Object[]> rows = handler.createQuery("SELECT t, t.income FROM LoadGraphTaxPayer t ORDER BY t.id", Object[].class)
                    .setHint(QueryHints.JPA_LOAD_GRAPH, graph).getResultList();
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
        sharedEmf.getCache().evictAll();
        try (EntityManager manager = sharedEmf.createEntityManager()) {
            CriteriaBuilder builder = manager.getCriteriaBuilder();
            CriteriaQuery<Tuple> criteria = builder.createTupleQuery();
            Root<TaxPayer> payer = criteria.from(TaxPayer.class);
            criteria.multiselect(payer.get("income"), payer).where(builder.equal(payer.get("id"), 1));
            TypedQuery<Tuple> query = manager.createQuery(criteria).setHint(QueryHints.QUERY_RESULTS_CACHE, true)
                    .setHint(QueryHints.READ_ONLY, true);
            assertFalse(sharedEmf.getPersistenceUnitUtil().isLoaded(query.getSingleResult().get(1), "bankAccounts"));
            query.setHint(QueryHints.JPA_LOAD_GRAPH, accounts(manager));
            assertAccounts(manager, (TaxPayer) query.getSingleResult().get(1));
        }
    }

    private <T> void assertCachedResult(String jpql, Class<T> type, String attribute, boolean readOnly,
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
                        query.setHint(QueryHints.JPA_LOAD_GRAPH, graph);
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

    private void withHandlers(Consumer<EntityHandler> test) {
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

    private static <T> List<T> select(EntityHandler handler, Class<T> type, String jpql) {
        return handler.createQuery(jpql, type).setHint(QueryHints.JPA_LOAD_GRAPH, accounts(handler)).getResultList();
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

    @Entity(name = "LoadGraphTaxPayer")
    @Table(name = "JPA_LOAD_GRAPH_PAYER")
    public static class TaxPayer {
        @Id
        protected int id;
        @Basic
        protected int income;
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
