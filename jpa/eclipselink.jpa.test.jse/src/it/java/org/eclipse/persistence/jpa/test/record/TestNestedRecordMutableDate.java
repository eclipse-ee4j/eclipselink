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

package org.eclipse.persistence.jpa.test.record;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.record.model.RecordNestedTemporalInner;
import org.eclipse.persistence.jpa.test.record.model.RecordNestedTemporalOuter;
import org.eclipse.persistence.jpa.test.record.model.RecordNestedTemporalOwner;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Date;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;

/**
 * Nested record embeddables inside an {@code @ElementCollection}: Outer embeds Inner
 * with a mutable {@code Date}. Isolation must hold across persistence contexts and
 * after rollback.
 */
@RunWith(EmfRunner.class)
public class TestNestedRecordMutableDate {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {
            RecordNestedTemporalOwner.class, RecordNestedTemporalOuter.class, RecordNestedTemporalInner.class },
            properties = @Property(name = PersistenceUnitProperties.TEMPORAL_MUTABLE, value = "true"))
    private EntityManagerFactory emf;

    @Test
    public void testNestedMutableDateIsNotSharedAcrossPersistenceContexts() {
        long original = persistItem(1L);
        EntityManager first = emf.createEntityManager();
        EntityManager second = emf.createEntityManager();
        try {
            first.getTransaction().begin();
            second.getTransaction().begin();
            Date firstDate = first.find(RecordNestedTemporalOwner.class, 1L).getItems().get(0).inner().occurred();
            Date secondDate = second.find(RecordNestedTemporalOwner.class, 1L).getItems().get(0).inner().occurred();
            assertNotSame(firstDate, secondDate);
            firstDate.setTime(original + 3_600_000L);
            assertEquals(original, secondDate.getTime());
        } finally {
            close(first);
            close(second);
        }
    }

    @Test
    public void testRolledBackNestedMutableDateIsNotCached() {
        long original = persistItem(2L);
        EntityManager writer = emf.createEntityManager();
        try {
            writer.getTransaction().begin();
            writer.find(RecordNestedTemporalOwner.class, 2L).getItems().get(0).inner().occurred()
                    .setTime(original + 3_600_000L);
            writer.getTransaction().rollback();
        } finally {
            close(writer);
        }

        EntityManager reader = emf.createEntityManager();
        try {
            assertEquals(original,
                    reader.find(RecordNestedTemporalOwner.class, 2L).getItems().get(0).inner().occurred().getTime());
        } finally {
            reader.close();
        }
    }

    private long persistItem(long id) {
        long original = (System.currentTimeMillis() / 1000L) * 1000L;
        EntityManager setup = emf.createEntityManager();
        try {
            setup.getTransaction().begin();
            setup.persist(new RecordNestedTemporalOwner(id, List.of(
                    new RecordNestedTemporalOuter("outer", new RecordNestedTemporalInner(new Date(original))))));
            setup.getTransaction().commit();
            return original;
        } finally {
            close(setup);
        }
    }

    private static void close(EntityManager em) {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        em.close();
    }
}
