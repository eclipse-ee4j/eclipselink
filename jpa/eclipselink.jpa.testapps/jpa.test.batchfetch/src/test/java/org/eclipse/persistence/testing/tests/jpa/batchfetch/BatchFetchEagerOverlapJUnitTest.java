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
//     12/27/2026 - Andreas Lemmer
//       - 2885: objects changed while an eager batch is read must not be cached outdated
package org.eclipse.persistence.testing.tests.jpa.batchfetch;

import jakarta.persistence.EntityManager;
import junit.framework.Test;
import junit.framework.TestSuite;
import org.eclipse.persistence.testing.framework.jpa.junit.JUnitTestCase;
import org.eclipse.persistence.testing.models.jpa.batchfetch.BatchFetchEagerTableCreator;
import org.eclipse.persistence.testing.models.jpa.batchfetch.EagerItem;
import org.eclipse.persistence.testing.models.jpa.batchfetch.EagerNameConverter;
import org.eclipse.persistence.testing.models.jpa.batchfetch.EagerOwner;
import org.eclipse.persistence.testing.models.jpa.batchfetch.EagerPart;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Another thread changes an object while the owners are read. The batch fetched for the first owner has selected
 * the item of the second owner already. It must be cached before the change invalidates it, not afterwards when
 * the second owner is built.
 */
public class BatchFetchEagerOverlapJUnitTest extends JUnitTestCase {
    /** The item of the second owner. */
    private static final long ITEM_ID = 20;
    /** The part of the second item. */
    private static final long PART_ID = 200;

    public BatchFetchEagerOverlapJUnitTest() {
        super();
    }

    public BatchFetchEagerOverlapJUnitTest(String name) {
        super(name);
    }

    public static Test suite() {
        TestSuite suite = new TestSuite();
        suite.setName("BatchFetchEagerOverlapJUnitTest");
        suite.addTest(new BatchFetchEagerOverlapJUnitTest("testSetup"));
        suite.addTest(new BatchFetchEagerOverlapJUnitTest("testDelete"));
        suite.addTest(new BatchFetchEagerOverlapJUnitTest("testBulkDelete"));
        suite.addTest(new BatchFetchEagerOverlapJUnitTest("testBulkUpdate"));
        suite.addTest(new BatchFetchEagerOverlapJUnitTest("testBulkDeleteOfNestedBatch"));
        return suite;
    }

    /**
     * The setup is done as a test, both to record its failure, and to allow execution in the server.
     */
    public void testSetup() {
        new BatchFetchEagerTableCreator().replaceTables(JUnitTestCase.getServerSession(getPersistenceUnitName()));
    }

    public void testDelete() {
        readWhile("owner2", em -> em.remove(em.find(EagerItem.class, ITEM_ID)));
        assertNull("The deleted item is found", findItem());
    }

    public void testBulkDelete() {
        readWhile("owner2", em -> {
            em.createQuery("DELETE FROM EagerPart p WHERE p.id = " + PART_ID).executeUpdate();
            em.createQuery("DELETE FROM EagerItem i WHERE i.id = " + ITEM_ID).executeUpdate();
        });
        assertNull("The deleted item is found", findItem());
    }

    public void testBulkUpdate() {
        readWhile("owner2", em -> em.createQuery("UPDATE EagerItem i SET i.name = 'new' WHERE i.id = " + ITEM_ID).executeUpdate());
        assertEquals("The old name is found", "new", findItem().getName());
    }

    /**
     * The batch fetched for the first item has selected the parts of the second one.
     */
    public void testBulkDeleteOfNestedBatch() {
        readWhile("item2", em -> em.createQuery("DELETE FROM EagerPart p WHERE p.id = " + PART_ID).executeUpdate());
        EntityManager em = createEntityManager();
        try {
            assertNull("The deleted part is found", em.find(EagerPart.class, PART_ID));
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * Read two owners with one item each, which has one part each. Commit the change when the owner or item with
     * the name is being built.
     */
    private void readWhile(String builtName, Consumer<EntityManager> change) {
        inTransaction(em -> {
            em.createQuery("DELETE FROM EagerPart p").executeUpdate();
            em.createQuery("DELETE FROM EagerItem i").executeUpdate();
            em.createQuery("DELETE FROM EagerOwner o").executeUpdate();
            for (long id = 1; id <= 2; id++) {
                EagerOwner owner = new EagerOwner(id, "owner" + id);
                EagerItem item = new EagerItem(id * 10, "item" + id);
                EagerPart part = new EagerPart(id * 100);
                owner.getItems().add(item);
                item.getParts().add(part);
                em.persist(part);
                em.persist(item);
                em.persist(owner);
            }
        });
        // Evicting only invalidates the objects.
        JUnitTestCase.getServerSession(getPersistenceUnitName()).getIdentityMapAccessor().initializeAllIdentityMaps();

        AtomicInteger changes = new AtomicInteger();
        EntityManager em = createEntityManager();
        try {
            EagerNameConverter.setReadListener(name -> {
                if (builtName.equals(name) && changes.getAndIncrement() == 0) {
                    try {
                        CompletableFuture.runAsync(() -> inTransaction(change)).get(30, TimeUnit.SECONDS);
                    } catch (Exception ex) {
                        throw new AssertionError("The change failed", ex);
                    }
                }
            });
            List<EagerOwner> owners = em.createQuery("SELECT o FROM EagerOwner o ORDER BY o.id", EagerOwner.class).getResultList();
            assertEquals("Not all owners are selected", 2, owners.size());
            assertEquals("Nothing was changed while reading", 1, changes.get());
            for (EagerOwner owner : owners) {
                assertEquals("Wrong number of items of owner " + owner.getId(), 1, owner.getItems().size());
                assertEquals("Wrong item of owner " + owner.getId(), owner.getId() * 10, owner.getItems().get(0).getId());
            }
        } finally {
            EagerNameConverter.setReadListener(null);
            closeEntityManager(em);
        }
    }

    private EagerItem findItem() {
        EntityManager em = createEntityManager();
        try {
            return em.find(EagerItem.class, ITEM_ID);
        } finally {
            closeEntityManager(em);
        }
    }

    private void inTransaction(Consumer<EntityManager> work) {
        EntityManager em = createEntityManager();
        try {
            beginTransaction(em);
            work.accept(em);
            commitTransaction(em);
        } finally {
            if (isTransactionActive(em)) {
                rollbackTransaction(em);
            }
            closeEntityManager(em);
        }
    }

    @Override
    public String getPersistenceUnitName() {
        return "batchfetch";
    }
}
