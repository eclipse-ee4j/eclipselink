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
//     12/20/2026: Doug Clarke
//       - #3162, #3147: Read a to-many fetch join apart from a hierarchical or paginated query (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query;

import static org.junit.Assert.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityHandler;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.JoinFetchQuoted;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * An element collection which is ordered by a column with a delimited name keeps the delimiters when it is read apart
 * from its owner.
 */
@RunWith(EmfRunner.class)
public class TestQuotedOrderFetchJoinPagination {

    private static final String JPQL = "SELECT q FROM JoinFetchQuoted q ORDER BY q.id";

    private static final Map<String, Function<JoinFetchQuoted, List<String>>> LAZY = Map.of("parts", JoinFetchQuoted::getParts,
            "orders", JoinFetchQuoted::getOrders, "customs", JoinFetchQuoted::getCustoms, "qualified", JoinFetchQuoted::getQualified);

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { JoinFetchQuoted.class })
    private EntityManagerFactory emf;

    /** The values are not inserted in their order. */
    @Before
    public void persistQuoted() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            if (em.createQuery("SELECT COUNT(q) FROM JoinFetchQuoted q", Long.class).getSingleResult() == 0) {
                for (long id = 1; id <= 2; id++) {
                    JoinFetchQuoted quoted = new JoinFetchQuoted(id);
                    for (String value : List.of("a" + id, "z" + id, "m" + id)) {
                        quoted.getFetched().add(value);
                        LAZY.values().forEach(getter -> getter.apply(quoted).add(value));
                    }
                    em.persist(quoted);
                }
            }
            em.getTransaction().commit();
        }
        emf.getCache().evictAll();
    }

    @Test
    public void testEntityManager() {
        try (EntityManager em = emf.createEntityManager()) {
            assertFetched(em);
        }
    }

    @Test
    public void testEntityAgent() {
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertFetched(agent);
        }
    }

    private void assertFetched(EntityHandler handler) {
        // A statement which joins a collection with a delimited column does not order it.
        for (JoinFetchQuoted quoted : handler.createQuery(JPQL, JoinFetchQuoted.class).getResultList()) {
            assertEquals(Set.copyOf(getDescending(quoted)), Set.copyOf(quoted.getFetched()));
        }
        for (int max : new int[] { 1, 10000 }) {
            emf.getCache().evictAll();
            if (handler instanceof EntityManager em) {
                em.clear();
            }
            List<JoinFetchQuoted> result = handler.createQuery(JPQL, JoinFetchQuoted.class).setMaxResults(max).getResultList();
            assertEquals(Math.min(max, 2), result.size());
            for (JoinFetchQuoted quoted : result) {
                assertEquals("page " + max, getDescending(quoted), List.copyOf(quoted.getFetched()));
            }
        }
    }

    @Test
    public void testLazyCollections() {
        LAZY.forEach((attribute, getter) -> {
            emf.getCache().evictAll();
            try (EntityManager em = emf.createEntityManager()) {
                JoinFetchQuoted quoted = em.find(JoinFetchQuoted.class, 2L);
                assertEquals(attribute, getDescending(quoted), List.copyOf(getter.apply(quoted)));
            }
        });
    }

    @Test
    public void testBatchFetchTypes() {
        for (BatchFetchType type : BatchFetchType.values()) {
            LAZY.forEach((attribute, getter) -> {
                emf.getCache().evictAll();
                try (EntityManager em = emf.createEntityManager()) {
                    List<JoinFetchQuoted> result = em.createQuery("SELECT q FROM JoinFetchQuoted q", JoinFetchQuoted.class)
                            .setHint(QueryHints.BATCH_TYPE, type).setHint(QueryHints.BATCH, "q." + attribute).getResultList();
                    assertEquals(2, result.size());
                    for (JoinFetchQuoted quoted : result) {
                        assertEquals(type + " " + attribute, getDescending(quoted), List.copyOf(getter.apply(quoted)));
                    }
                }
            });
        }
    }

    private static List<String> getDescending(JoinFetchQuoted quoted) {
        long id = quoted.getId();
        return List.of("z" + id, "m" + id, "a" + id);
    }
}
