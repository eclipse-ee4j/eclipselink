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
package org.eclipse.persistence.jpa.entityagent;

import java.util.List;
import java.util.stream.IntStream;

import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.eclipse.persistence.jpa.entityagent.model.AgentAddress;
import org.eclipse.persistence.jpa.entityagent.model.AgentCacheRecord;
import org.eclipse.persistence.jpa.entityagent.model.AgentRecord;
import org.eclipse.persistence.jpa.entityagent.model.AgentSpecialRecord;
import org.eclipse.persistence.jpa.entityagent.model.AgentTarget;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(EmfRunner.class)
public class TestMultipleReadConsistency {
    @Emf(createTables = DDLGen.DROP_CREATE,
            classes = {BatchItem.class, AgentRecord.class, AgentTarget.class, AgentSpecialRecord.class,
                    AgentCacheRecord.class, MissingInCallback.class},
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory emf;

    @Entity(name = "MultiReadReviewItem")
    @Table(name = "MULTI_READ_REVIEW_ITEM")
    @org.eclipse.persistence.annotations.ChangeTracking(org.eclipse.persistence.annotations.ChangeTrackingType.DEFERRED)
    public static class BatchItem {
        @Id
        public int id;
        public String label;
    }

    private void persistBatch(int id) {
        var item = new BatchItem();
        item.id = id;
        item.label = "value";
        emf.runInTransaction(em -> em.persist(item));
    }

    @Test
    public void staleAfterUpdateFlushClear() {
        persistBatch(601);
        try (var em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                em.find(BatchItem.class, 601).label = "updated";
                em.flush();
                em.clear();
                assertEquals("updated", em.getMultiple(BatchItem.class, List.of(601)).get(0).label);
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    @Test
    public void absentAfterDeleteFlushClear() {
        persistBatch(602);
        try (var em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                em.remove(em.find(BatchItem.class, 602));
                em.flush();
                em.clear();
                assertNull(em.findMultiple(BatchItem.class, List.of(602)).get(0));
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    @Test
    public void duplicateCallbacks() {
        emf.runInTransaction(em -> em.persist(new AgentCacheRecord(605L, "value")));
        try (EntityAgent agent = emf.createEntityAgent()) {
            var rows = agent.findMultiple(AgentCacheRecord.class, List.of(605L, 605L));
            assertEquals(1, rows.get(0).loads);
            assertEquals(1, rows.get(1).loads);
        }
    }

    @Test
    public void agentRefreshMissRollback() {
        emf.runInTransaction(em -> em.persist(new AgentCacheRecord(606L, "stored")));
        try (var em = emf.createEntityManager()) {
            assertNotNull(em.find(AgentCacheRecord.class, 606L));
        }
        assertTrue(emf.getCache().contains(AgentCacheRecord.class, 606L));
        try (EntityAgent agent = emf.createEntityAgent()) {
            agent.getTransaction().begin();
            try {
                agent.delete(agent.get(AgentCacheRecord.class, 606L));
                assertNull(agent.findMultiple(AgentCacheRecord.class, List.of(606L), CacheStoreMode.REFRESH).get(0));
            } finally {
                agent.getTransaction().rollback();
            }
            assertTrue(emf.getCache().contains(AgentCacheRecord.class, 606L));
        }
    }

    @Test
    public void duplicateMutableEmbeddable() {
        var row = new AgentRecord(620L, "ship");
        row.address = new AgentAddress("Rome");
        emf.runInTransaction(em -> em.persist(row));
        try (var agent = emf.createEntityAgent()) {
            var rows = agent.findMultiple(AgentRecord.class, List.of(620L, 620L));
            rows.getFirst().address.city = "Paris";
            assertEquals("Rome", rows.getLast().address.city);
        }
    }

    @Test
    public void scalarListOver2100() {
        var ids = IntStream.rangeClosed(1, 2500).boxed().toList();
        try (EntityAgent agent = emf.createEntityAgent()) {
            assertEquals(2500, agent.findMultiple(BatchItem.class, ids).size());
        }
    }

    @Test
    public void getMultipleWithMissingIdInTransaction() {
        try (var em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                assertThrows(EntityNotFoundException.class, () -> em.getMultiple(BatchItem.class, List.of(-100)));
                assertFalse(em.getTransaction().getRollbackOnly());
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    @Test
    public void missingRelatedRowInCallbackMarksRollback() {
        var row = new MissingInCallback();
        row.id = 613;
        emf.runInTransaction(em -> em.persist(row));
        emf.getCache().evictAll();
        try (var em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                assertThrows(EntityNotFoundException.class, () -> em.findMultiple(MissingInCallback.class, List.of(613)));
                assertTrue(em.getTransaction().getRollbackOnly());
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    @Entity(name = "ReviewMissingCallback")
    @Table(name = "REVIEW_MISSING_CB")
    public static class MissingInCallback {
        @Id public int id;

        @jakarta.persistence.PostLoad
        public void loaded() {
            throw new EntityNotFoundException("missing relation");
        }
    }
}
