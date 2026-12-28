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
package org.eclipse.persistence.jpa.graphfetchoptions;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.NamedQuery;
import jakarta.persistence.Query;
import jakarta.persistence.QueryHint;
import jakarta.persistence.Table;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.JpaQuery;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.queries.LoadGroup;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/** A query and the queries made from it do not share their load group. */
@RunWith(EmfRunner.class)
public class TestQueryGroupIsolation {
    private static final String JPQL = "select r from QueryGroupRecord r";

    @Emf(name = "query-group-isolation", createTables = DDLGen.DROP_CREATE, classes = QueryGroupRecord.class,
            properties = {@Property(name = "jakarta.persistence.validation.mode", value = "NONE"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @Before
    public void seed() {
        emf.runInTransaction(manager -> {
            if (manager.find(QueryGroupRecord.class, 1) == null) {
                manager.persist(new QueryGroupRecord(1));
            }
        });
    }

    /** Changes of the original query after addNamedQuery. */
    @Test
    public void addedNamedQueryKeepsItsLoadGroup() {
        // Not the same method.
        List<BiConsumer<String, TypedQuery<QueryGroupRecord>>> addNamedQuery = List.of(
                (name, query) -> emf.addNamedQuery(name, query),
                (name, query) -> emf.addNamedQuery(name, (Query) query));
        addNamedQuery.forEach(add -> {
            LoadGroup group = tags();
            try (EntityManager manager = emf.createEntityManager()) {
                TypedQuery<QueryGroupRecord> source = manager.createQuery(JPQL, QueryGroupRecord.class)
                        .setHint(QueryHints.LOAD_GROUP, group);
                add.accept("QueryGroup.added", source);
                // The original query uses this group, the named one has its own.
                group.addAttribute("notes");
                assertLoaded(source, "tags", "notes");
            }
            assertNamedQuery("QueryGroup.added", "tags");
            try (EntityManager manager = emf.createEntityManager()) {
                TypedQuery<QueryGroupRecord> source = manager.createQuery(JPQL, QueryGroupRecord.class)
                        .setHint(QueryHints.LOAD_GROUP, tags());
                add.accept("QueryGroup.hint", source);
                source.setHint(QueryHints.LOAD_GROUP_ATTRIBUTE, "notes");
                assertLoaded(source, "tags", "notes");
            }
            assertNamedQuery("QueryGroup.hint", "tags");
        });
    }

    @Test
    public void addedNamedQueryKeepsItsLoadGraph() {
        try (EntityManager manager = emf.createEntityManager()) {
            EntityGraph<QueryGroupRecord> graph = manager.createEntityGraph(QueryGroupRecord.class);
            graph.addAttributeNodes("tags");
            TypedQuery<QueryGroupRecord> source = manager.createQuery(JPQL, QueryGroupRecord.class)
                    .setHint(QueryHints.JPA_LOAD_GRAPH, graph);
            emf.addNamedQuery("QueryGroup.graph", source);
            source.setHint(QueryHints.LOAD_GROUP_ATTRIBUTE, "notes");
        }
        assertNamedQuery("QueryGroup.graph", "tags");
    }

    /** Changes of a query created from a named one. */
    @Test
    public void createdQueryDoesNotChangeNamedQuery() {
        assertNamedQuery("QueryGroup.declared", "tags");
        try (EntityManager manager = emf.createEntityManager()) {
            assertLoaded(manager.createNamedQuery("QueryGroup.declared", QueryGroupRecord.class)
                    .setHint(QueryHints.LOAD_GROUP_ATTRIBUTE, "notes"), "tags", "notes");
        }
        assertNamedQuery("QueryGroup.declared", "tags");
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertLoaded(agent.createNamedQuery("QueryGroup.declared", QueryGroupRecord.class)
                    .setHint(QueryHints.LOAD_GROUP_ATTRIBUTE, "notes"), "tags", "notes");
        }
        assertNamedQuery("QueryGroup.declared", "tags");
        try (EntityManager manager = emf.createEntityManager()) {
            JpaQuery<?> query = manager.createNamedQuery("QueryGroup.declared").unwrap(JpaQuery.class);
            ((ObjectLevelReadQuery) query.getDatabaseQuery()).getLoadGroup().addAttribute("notes");
        }
        assertNamedQuery("QueryGroup.declared", "tags");
    }

    private static LoadGroup tags() {
        LoadGroup group = new LoadGroup();
        group.addAttribute("tags");
        return group;
    }

    private void assertNamedQuery(String name, String... attributes) {
        try (EntityManager manager = emf.createEntityManager()) {
            assertLoaded(manager.createNamedQuery(name, QueryGroupRecord.class), attributes);
        }
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertLoaded(agent.createNamedQuery(name, QueryGroupRecord.class), attributes);
        }
    }

    private void assertLoaded(TypedQuery<QueryGroupRecord> query, String... attributes) {
        QueryGroupRecord row = query.getSingleResult();
        assertEquals(List.of(attributes),
                Stream.of("tags", "notes").filter(each -> emf.getPersistenceUnitUtil().isLoaded(row, each)).toList());
    }

    @Entity(name = "QueryGroupRecord")
    @Table(name = "JPA_QUERY_GROUP")
    @NamedQuery(name = "QueryGroup.declared", query = JPQL,
            hints = @QueryHint(name = QueryHints.LOAD_GROUP_ATTRIBUTE, value = "tags"))
    public static class QueryGroupRecord {
        @Id
        private int id;
        private String text = "text";
        @ElementCollection
        @CollectionTable(name = "JPA_QUERY_GROUP_TAG")
        private List<String> tags = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "JPA_QUERY_GROUP_NOTE")
        private List<String> notes = new ArrayList<>();

        public QueryGroupRecord() {
        }

        QueryGroupRecord(int id) {
            this.id = id;
            tags.add("tag");
            notes.add("note");
        }
    }
}
