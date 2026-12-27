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
import org.eclipse.persistence.testing.models.jpa.batchfetch.EagerNode;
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
    /** The child of the second child in the tree. */
    private static final long LEAF_ID = 200;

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
        suite.addTest(new BatchFetchEagerOverlapJUnitTest("testBulkDeleteInTree"));
        suite.addTest(new BatchFetchEagerOverlapJUnitTest("testBulkUpdateInTree"));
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
        assertNull("The deleted part is found", find(EagerPart.class, PART_ID));
    }

    /**
     * The nested batch is of the same relationship, but has other source objects.
     */
    public void testBulkDeleteInTree() {
        readTreeWhile(em -> em.createQuery("DELETE FROM EagerNode n WHERE n.id = " + LEAF_ID).executeUpdate());
        assertNull("The deleted node is found", find(EagerNode.class, LEAF_ID));
    }

    public void testBulkUpdateInTree() {
        readTreeWhile(em -> em.createQuery("UPDATE EagerNode n SET n.name = 'new' WHERE n.id = " + LEAF_ID).executeUpdate());
        assertEquals("The old name is found", "new", find(EagerNode.class, LEAF_ID).getName());
    }

    /**
     * Read two roots with one child each, which has one child each. Commit the change when the second child is
     * being built.
     */
    private void readTreeWhile(Consumer<EntityManager> change) {
        inTransaction(em -> {
            em.createNativeQuery("UPDATE BATCH_IN_EAGER_NODE SET PARENT_ID = NULL").executeUpdate();
            em.createQuery("DELETE FROM EagerNode n").executeUpdate();
            for (long id = 1; id <= 2; id++) {
                EagerNode root = new EagerNode(id, "root" + id);
                EagerNode child = new EagerNode(id * 10, "child" + id);
                EagerNode leaf = new EagerNode(id * 100, "leaf" + id);
                root.getChildren().add(child);
                child.getChildren().add(leaf);
                em.persist(leaf);
                em.persist(child);
                em.persist(root);
            }
        });
        List<EagerNode> roots = readWhile("child2", change, "SELECT n FROM EagerNode n WHERE n.id <= 2 ORDER BY n.id", EagerNode.class);
        for (EagerNode root : roots) {
            assertEquals("Wrong number of children of root " + root.getId(), 1, root.getChildren().size());
            EagerNode child = root.getChildren().get(0);
            assertEquals("Wrong child of root " + root.getId(), root.getId() * 10, child.getId());
            assertEquals("Wrong number of children of child " + child.getId(), 1, child.getChildren().size());
            assertEquals("Wrong child of child " + child.getId(), root.getId() * 100, child.getChildren().get(0).getId());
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
        List<EagerOwner> owners = readWhile(builtName, change, "SELECT o FROM EagerOwner o ORDER BY o.id", EagerOwner.class);
        for (EagerOwner owner : owners) {
            assertEquals("Wrong number of items of owner " + owner.getId(), 1, owner.getItems().size());
            assertEquals("Wrong item of owner " + owner.getId(), owner.getId() * 10, owner.getItems().get(0).getId());
        }
    }

    private <T> List<T> readWhile(String builtName, Consumer<EntityManager> change, String jpql, Class<T> type) {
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
            List<T> objects = em.createQuery(jpql, type).getResultList();
            assertEquals("Not all objects are selected", 2, objects.size());
            assertEquals("Nothing was changed while reading", 1, changes.get());
            return objects;
        } finally {
            EagerNameConverter.setReadListener(null);
            closeEntityManager(em);
        }
    }

    private EagerItem findItem() {
        return find(EagerItem.class, ITEM_ID);
    }

    private <T> T find(Class<T> type, long id) {
        EntityManager em = createEntityManager();
        try {
            return em.find(type, id);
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
