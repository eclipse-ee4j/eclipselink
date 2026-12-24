/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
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

import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.QuerySyntaxEntity;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * A parameter that is used in {@code :value IS NULL} and in a comparison must work
 * in either order inside an {@code OR}, whether it is bound to null or not.
 */
@RunWith(EmfRunner.class)
public class TestNullParameterTypeInference {

    private static final String COMPARISON_FIRST = """
            SELECT s
            FROM QuerySyntaxEntity s
            WHERE (s.intVal1 = :value OR (:value IS NULL AND s.intVal1 IS NULL))
            """;

    private static final String IS_NULL_FIRST = """
            SELECT s
            FROM QuerySyntaxEntity s
            WHERE ((:value IS NULL AND s.intVal1 IS NULL) OR s.intVal1 = :value)
            """;

    @Emf(name = "defaultEMF",
         createTables = DDLGen.DROP_CREATE,
         classes = { QuerySyntaxEntity.class })
    private EntityManagerFactory emf;

    @Test
    public void testNullParameterForOrIsNull() {
        if (emf == null) {
            return;
        }

        populate();

        Assert.assertEquals(List.of(1L), findIds(COMPARISON_FIRST, null));
        Assert.assertEquals(List.of(1L), findIds(IS_NULL_FIRST, null));
        Assert.assertEquals(List.of(2L), findIds(COMPARISON_FIRST, 7));
        Assert.assertEquals(List.of(2L), findIds(IS_NULL_FIRST, 7));
    }

    private void populate() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.persist(new QuerySyntaxEntity(1L));
            QuerySyntaxEntity seven = new QuerySyntaxEntity(2L);
            seven.setIntVal1(7);
            em.persist(seven);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private List<Long> findIds(String jpql, Integer value) {
        EntityManager em = emf.createEntityManager();
        try {
            TypedQuery<QuerySyntaxEntity> q = em.createQuery(jpql, QuerySyntaxEntity.class);
            q.setParameter("value", value);
            return q.getResultList().stream().map(QuerySyntaxEntity::getId).sorted().toList();
        } finally {
            em.close();
        }
    }
}
