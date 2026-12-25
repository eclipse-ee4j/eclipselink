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
//     12/14/2026: Doug Clarke
//       - #3162, #3147: Read a to-many fetch join apart from a hierarchical or paginated query (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.SQLListener;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchLabeled;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Pagination keeps the order of the collections which the mappings fetch join, and returns them loaded.
 */
@RunWith(EmfRunner.class)
public class TestOrderedFetchJoinPagination {

    private static final String JPQL = "SELECT l FROM JoinFetchLabeled l ORDER BY l.id";

    /**
     * One page of one entity, and a page with room for all the joined rows. Without pagination 5.0 does not load these
     * fetch joined collections in their order (master does since #3025), so that case is not part of this test.
     */
    private static final int[] PAGES = { 1, 2, 10000 };

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { JoinFetchLabeled.class, JoinFetchLabeled.Remark.class,
            JoinFetchLabeled.Target.class })
    private EntityManagerFactory emf;

    @SQLListener
    private List<String> sql;

    /** The values are not inserted in their order. The entity 3 has no values. */
    @Before
    public void persistLabeled() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            if (em.createQuery("SELECT COUNT(l) FROM JoinFetchLabeled l", Long.class).getSingleResult() == 0) {
                for (long id = 1; id <= 3; id++) {
                    JoinFetchLabeled labeled = new JoinFetchLabeled(id);
                    em.persist(labeled);
                    if (id == 3) {
                        continue;
                    }
                    for (String value : List.of("a" + id, "z" + id, "m" + id)) {
                        labeled.getLabels().add(value);
                        labeled.getRanked().add(value);
                        labeled.getRemarks().add(new JoinFetchLabeled.Remark(value));
                        JoinFetchLabeled.Target target = new JoinFetchLabeled.Target(id * 1000 + value.charAt(0), value);
                        em.persist(target);
                        labeled.getTargets().add(target);
                    }
                }
            }
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();
    }

    @Test
    public void testEntityManager() {
        for (int max : PAGES) {
            emf.getCache().evictAll();
            try (EntityManager em = emf.createEntityManager()) {
                List<JoinFetchLabeled> result = read(em, max);
                assertLoaded(max, result);
                assertOrdered(max, result);
            }
        }
    }

    /** The collections are loaded before the result is returned, so they are there after the entity manager is closed. */
    @Test
    public void testDetachedResult() {
        for (int max : PAGES) {
            emf.getCache().evictAll();
            List<JoinFetchLabeled> result;
            try (EntityManager em = emf.createEntityManager()) {
                result = read(em, max);
            }
            assertLoaded(max, result);
            assertOrdered(max, result);
        }
    }

    /** The collections of an entity which is serialized can not be read later. */
    @Test
    public void testSerializedResult() throws Exception {
        for (int max : PAGES) {
            emf.getCache().evictAll();
            List<JoinFetchLabeled> result;
            try (EntityManager em = emf.createEntityManager()) {
                result = read(em, max);
            }
            for (JoinFetchLabeled labeled : result) {
                PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
                assertTrue("page " + max, util.isLoaded(labeled, "labels"));
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
                out.writeObject(result.stream().map(JoinFetchLabeled::getLabels).toList());
            }
            try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                List<?> labels = (List<?>)in.readObject();
                assertEquals(result.size(), labels.size());
                assertEquals(List.of("z1", "m1", "a1"), List.copyOf((List<?>)labels.get(0)));
            }
        }
    }

    /** Loading the collections of a page takes one statement for each collection. */
    @Test
    public void testStatements() {
        sql.clear();
        try (EntityManager em = emf.createEntityManager()) {
            assertOrdered(3, read(em, 3));
        }
        assertEquals(sql.toString(), 5, sql.size());
        // The collections are cached now.
        sql.clear();
        try (EntityManager em = emf.createEntityManager()) {
            assertOrdered(3, read(em, 3));
        }
        assertEquals(sql.toString(), 1, sql.size());
    }

    /** Each type of batch fetching keeps the order too. */
    @Test
    public void testBatchFetchTypes() {
        for (BatchFetchType type : BatchFetchType.values()) {
            for (int max : PAGES) {
                emf.getCache().evictAll();
                try (EntityManager em = emf.createEntityManager()) {
                    TypedQuery<JoinFetchLabeled> query = em.createQuery(JPQL, JoinFetchLabeled.class)
                            .setHint(QueryHints.BATCH_TYPE, type).setHint(QueryHints.BATCH, "l.labels");
                    assertOrdered(max, (max == 0 ? query : query.setMaxResults(max)).getResultList());
                }
            }
        }
    }

    private static List<JoinFetchLabeled> read(EntityManager handler, int max) {
        TypedQuery<JoinFetchLabeled> query = handler.createQuery(JPQL, JoinFetchLabeled.class);
        return (max == 0 ? query : query.setMaxResults(max)).getResultList();
    }

    private void assertLoaded(int max, List<JoinFetchLabeled> result) {
        PersistenceUnitUtil util = emf.getPersistenceUnitUtil();
        for (JoinFetchLabeled labeled : result) {
            for (String attribute : List.of("labels", "ranked", "remarks", "targets")) {
                assertTrue("page " + max + ", " + attribute, util.isLoaded(labeled, attribute));
            }
        }
    }

    private static void assertOrdered(int max, List<JoinFetchLabeled> result) {
        assertEquals(List.of(1L, 2L, 3L).subList(0, max == 0 ? 3 : Math.min(max, 3)),
                result.stream().map(JoinFetchLabeled::getId).toList());
        for (JoinFetchLabeled labeled : result) {
            long id = labeled.getId();
            String page = "page " + max + ", entity " + id;
            List<String> descending = id == 3 ? List.of() : List.of("z" + id, "m" + id, "a" + id);
            assertEquals(page, descending, List.copyOf(labeled.getLabels()));
            assertEquals(page, id == 3 ? List.of() : List.of("a" + id, "z" + id, "m" + id), List.copyOf(labeled.getRanked()));
            assertEquals(page, descending, labeled.getRemarks().stream().map(JoinFetchLabeled.Remark::getText).toList());
            assertEquals(page, descending, labeled.getTargets().stream().map(JoinFetchLabeled.Target::getName).toList());
        }
    }
}
