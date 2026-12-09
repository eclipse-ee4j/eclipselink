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
import org.eclipse.persistence.jpa.test.record.model.RecordNestedTemporalOverrideOwner;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.sql.Timestamp;
import java.util.Date;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * Nested record embeddables with {@code @AttributeOverride} on a nested temporal
 * field must survive shared-cache eviction and reload from the overridden column.
 */
@RunWith(EmfRunner.class)
public class TestNestedRecordAttributeOverride {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {
            RecordNestedTemporalOverrideOwner.class, RecordNestedTemporalOuter.class, RecordNestedTemporalInner.class },
            properties = @Property(name = PersistenceUnitProperties.TEMPORAL_MUTABLE, value = "true"))
    private EntityManagerFactory emf;

    @Test
    public void testOverriddenNestedDateReloadsAfterSharedCacheEviction() {
        long original = (System.currentTimeMillis() / 1000L) * 1000L;
        EntityManager setup = emf.createEntityManager();
        try {
            setup.getTransaction().begin();
            setup.persist(new RecordNestedTemporalOverrideOwner(1L, List.of(
                    new RecordNestedTemporalOuter("outer", new RecordNestedTemporalInner(new Date(original))))));
            setup.getTransaction().commit();

            Timestamp fromColumn = (Timestamp) setup.createNativeQuery(
                    "SELECT ACTUAL_TS FROM RNTO_OVERRIDE_ITEMS WHERE OWNER_ID = 1")
                    .getSingleResult();
            assertEquals(original, fromColumn.getTime());
        } finally {
            close(setup);
        }

        emf.getCache().evictAll();

        EntityManager reader = emf.createEntityManager();
        try {
            RecordNestedTemporalOverrideOwner found = reader.find(RecordNestedTemporalOverrideOwner.class, 1L);
            assertNotNull(found);
            assertNotNull(found.getItems());
            assertEquals(1, found.getItems().size());
            Date reloaded = found.getItems().get(0).inner().occurred();
            assertNotNull(reloaded);
            assertEquals(original, reloaded.getTime());
        } finally {
            reader.close();
        }
    }

    private static void close(EntityManager em) {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        em.close();
    }
}
