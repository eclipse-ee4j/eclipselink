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

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntFunction;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.SimpleQueryEntity;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertNotNull;

/** A named query is always found, also while another thread adds named queries. */
@RunWith(EmfRunner.class)
public class TestNamedQueryConcurrency {

    private static final int ADDED = 200_000;

    @Emf(classes = { SimpleQueryEntity.class })
    private EntityManagerFactory emf;

    @Test
    public void testLookupWhileQueryIsReplaced() throws Exception {
        lookupWhileAdding("replaced", i -> "replaced");
    }

    @Test
    public void testLookupWhileOthersAreAdded() throws Exception {
        lookupWhileAdding("existing", i -> "added" + i);
    }

    private void lookupWhileAdding(String name, IntFunction<String> added) throws Exception {
        try (EntityManager em = emf.createEntityManager()) {
            TypedQuery<SimpleQueryEntity> query = em.createQuery("SELECT e FROM SimpleQueryEntity e", SimpleQueryEntity.class);
            emf.addNamedQuery(name, query);
            AtomicBoolean done = new AtomicBoolean();
            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<?> create = executor.submit(() -> {
                    try (EntityManager other = emf.createEntityManager()) {
                        while (!done.get()) {
                            other.createNamedQuery(name, SimpleQueryEntity.class);
                        }
                    }
                });
                // Iterates over all queries, so it only looks at the few at the start.
                Future<?> names = executor.submit(() -> {
                    for (int i = 0; i < 200 && !done.get(); i++) {
                        assertNotNull(emf.getNamedQueries(SimpleQueryEntity.class).get(name));
                    }
                });
                for (int i = 0; i < ADDED && !create.isDone(); i++) {
                    emf.addNamedQuery(added.apply(i), query);
                }
                done.set(true);
                create.get(1, TimeUnit.MINUTES);
                names.get(1, TimeUnit.MINUTES);
            } finally {
                done.set(true);
                executor.shutdownNow();
            }
        }
    }
}
