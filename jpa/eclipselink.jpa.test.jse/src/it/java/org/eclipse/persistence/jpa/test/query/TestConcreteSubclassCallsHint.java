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

package org.eclipse.persistence.jpa.test.query;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.function.Function;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;

import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.config.QueryType;
import org.eclipse.persistence.descriptors.DescriptorQueryManager;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.CallCacheChild;
import org.eclipse.persistence.jpa.test.query.model.CallCacheParent;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * The concrete subclass calls cache hint must also apply when a descriptor query is executed in
 * place of the query the hint was set on.
 */
@RunWith(EmfRunner.class)
public class TestConcreteSubclassCallsHint {

    @Emf(name = "callCacheEMF", classes = { CallCacheParent.class, CallCacheChild.class }, createTables = DDLGen.DROP_CREATE)
    private EntityManagerFactory emf;

    @Test
    public void testHintWithDescriptorReadObjectQuery() {
        persistChild(1);
        // every descriptor has a read object query, used for primary key lookups
        assertHintApplied(queryManager().getReadObjectQuery(), em -> {
            Query query = em.createQuery("SELECT p FROM CallCacheParent p WHERE p.id = :id");
            query.setHint(QueryHints.QUERY_TYPE, QueryType.ReadObject);
            query.setParameter("id", 1);
            return query;
        });
    }

    @Test
    public void testHintWithDescriptorReadAllQuery() {
        persistChild(2);
        queryManager().setReadAllQuery(new ReadAllQuery(CallCacheParent.class));
        try {
            assertHintApplied(queryManager().getReadAllQuery(),
                    em -> em.createQuery("SELECT p FROM CallCacheParent p"));
        } finally {
            queryManager().setReadAllQuery((ReadAllQuery) null);
        }
    }

    private void assertHintApplied(ObjectLevelReadQuery descriptorQuery, Function<EntityManager, Query> query) {
        // the descriptor query caches by default
        assertTrue("no hint", isCallCached(descriptorQuery, query, null));
        assertFalse("hint false", isCallCached(descriptorQuery, query, HintValues.FALSE));

        descriptorQuery.setShouldCacheConcreteSubclassCalls(false);
        try {
            assertFalse("descriptor disabled, no hint", isCallCached(descriptorQuery, query, null));
            assertTrue("descriptor disabled, hint true", isCallCached(descriptorQuery, query, HintValues.TRUE));
        } finally {
            descriptorQuery.setShouldCacheConcreteSubclassCalls(true);
        }
    }

    private boolean isCallCached(ObjectLevelReadQuery descriptorQuery, Function<EntityManager, Query> query,
            String hintValue) {
        descriptorQuery.getConcreteSubclassCalls().clear();
        emf.getCache().evictAll();
        EntityManager em = emf.createEntityManager();
        try {
            Query jpqlQuery = query.apply(em);
            if (hintValue != null) {
                jpqlQuery.setHint(QueryHints.CACHE_CONCRETE_SUBCLASS_CALLS, hintValue);
            }
            assertEquals(CallCacheChild.class, jpqlQuery.getResultList().get(0).getClass());
        } finally {
            em.close();
        }
        return !descriptorQuery.getConcreteSubclassCalls().isEmpty();
    }

    private DescriptorQueryManager queryManager() {
        return JpaHelper.getServerSession(emf).getDescriptor(CallCacheParent.class).getQueryManager();
    }

    private void persistChild(int id) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            if (em.find(CallCacheParent.class, id) == null) {
                em.persist(new CallCacheChild(id, "child"));
            }
            em.getTransaction().commit();
        } finally {
            em.close();
        }
    }
}
