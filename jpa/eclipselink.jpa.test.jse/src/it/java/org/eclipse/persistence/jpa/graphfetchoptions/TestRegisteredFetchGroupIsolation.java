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
import java.util.stream.Stream;

import jakarta.persistence.Basic;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.annotations.FetchAttribute;
import org.eclipse.persistence.annotations.FetchGroup;
import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.JpaQuery;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/** Fetch group hints change only the group of their own query, and the query reads the added attributes. */
@RunWith(EmfRunner.class)
public class TestRegisteredFetchGroupIsolation {
    private static final String JPQL = "select r from FetchGroupRecord r";

    @Emf(name = "registered-fetch-group-isolation", createTables = DDLGen.DROP_CREATE, classes = FetchGroupRecord.class,
            properties = {@Property(name = "jakarta.persistence.validation.mode", value = "NONE"),
                    @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @Before
    public void seed() {
        emf.runInTransaction(manager -> {
            if (manager.find(FetchGroupRecord.class, 1) == null) {
                manager.persist(new FetchGroupRecord(1));
            }
        });
    }

    @Test
    public void attributeHintKeepsNamedGroup() {
        assertLoaded(named("FetchGroupRecord.title"), "title");
        TypedQuery<FetchGroupRecord> query = named("FetchGroupRecord.title");
        assertLoaded(query, "title");
        query.setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, "author");
        assertLoaded(query, "title", "author");
        assertLoaded(named("FetchGroupRecord.title"), "title");
    }

    /** A new query is already prepared, with the default group. */
    @Test
    public void attributeHintOnNewQuery() {
        assertLoaded(create().setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, "details"), "title", "author", "details");
        assertLoaded(create(), "title", "author");
    }

    @Test
    public void attributeHintKeepsDefaultGroup() {
        // Without the hint, the query gets a copy of the group from the cache of parsed queries.
        TypedQuery<FetchGroupRecord> query = create().setHint(QueryHints.FETCH_GROUP_DEFAULT, HintValues.TRUE);
        assertLoaded(query, "title", "author");
        query.setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, "details");
        assertLoaded(query, "title", "author", "details");
        assertLoaded(create().setHint(QueryHints.FETCH_GROUP_DEFAULT, HintValues.TRUE), "title", "author");
    }

    @Test
    public void loadHintKeepsNamedGroup() {
        assertLoaded(named("FetchGroupRecord.tags"));
        TypedQuery<FetchGroupRecord> query = named("FetchGroupRecord.tags");
        assertLoaded(query);
        query.setHint(QueryHints.FETCH_GROUP_LOAD, HintValues.TRUE);
        assertLoaded(query, "tags");
        assertLoaded(named("FetchGroupRecord.tags"));
    }

    private TypedQuery<FetchGroupRecord> create() {
        // Closed with the factory. A new persistence context for each query.
        return emf.createEntityManager().createQuery(JPQL, FetchGroupRecord.class);
    }

    private TypedQuery<FetchGroupRecord> named(String fetchGroup) {
        return create().setHint(QueryHints.FETCH_GROUP_NAME, fetchGroup);
    }

    private void assertLoaded(TypedQuery<FetchGroupRecord> query, String... attributes) {
        query.unwrap(JpaQuery.class).getEntityManager().clear();
        FetchGroupRecord row = query.getSingleResult();
        assertEquals(List.of(attributes), Stream.of("title", "author", "details", "tags")
                .filter(each -> emf.getPersistenceUnitUtil().isLoaded(row, each)).toList());
        // An attribute that counts as loaded must have been read, a merge writes its value to the database.
        for (String attribute : attributes) {
            assertEquals(attribute, row.value(attribute));
        }
    }

    @Entity(name = "FetchGroupRecord")
    @Table(name = "FETCH_GROUP_RECORD")
    @FetchGroup(name = "FetchGroupRecord.title", attributes = @FetchAttribute(name = "title"))
    @FetchGroup(name = "FetchGroupRecord.tags", attributes = @FetchAttribute(name = "tags"))
    public static class FetchGroupRecord {
        @Id
        private int id;
        private String title = "title";
        private String author = "author";
        @Basic(fetch = FetchType.LAZY)
        private String details = "details";
        @ElementCollection
        @CollectionTable(name = "FETCH_GROUP_RECORD_TAGS")
        private List<String> tags = new ArrayList<>(List.of("tags"));

        protected FetchGroupRecord() {
        }

        FetchGroupRecord(int id) {
            this.id = id;
        }

        String value(String attribute) {
            return switch (attribute) {
                case "title" -> title;
                case "author" -> author;
                case "details" -> details;
                default -> String.join(",", tags);
            };
        }
    }

    @Test
    public void multipleCompletesPartialHit() {
        try (var manager = emf.createEntityManager()) {
            var row = manager.createQuery(JPQL, FetchGroupRecord.class)
                    .setHint(QueryHints.FETCH_GROUP_NAME, "FetchGroupRecord.title").getSingleResult();
            assertEquals(false, emf.getPersistenceUnitUtil().isLoaded(row, "author"));
            var again = manager.getMultiple(FetchGroupRecord.class, List.of(1)).getFirst();
            assertEquals(true, emf.getPersistenceUnitUtil().isLoaded(again, "author"));
        }
    }
}
