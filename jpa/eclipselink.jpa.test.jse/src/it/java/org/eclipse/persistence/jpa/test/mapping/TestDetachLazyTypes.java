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

package org.eclipse.persistence.jpa.test.mapping;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKey;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;

import org.eclipse.persistence.annotations.BatchFetch;
import org.eclipse.persistence.annotations.BatchFetchType;
import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Detach with cascade over all types of relationships that are not read when their owner is detached.
 */
@RunWith(EmfRunner.class)
public class TestDetachLazyTypes {

    private static final int CHAIN = 120;

    @Emf(name = "DetachShared", createTables = DDLGen.DROP_CREATE, classes = { Node.class, Links.class })
    private EntityManagerFactory shared;

    @Emf(name = "DetachIsolated", classes = { Node.class, Links.class },
            properties = { @Property(name = "eclipselink.cache.shared.default", value = "false") })
    private EntityManagerFactory isolated;

    @Before
    public void createEntities() {
        inTransaction(shared, em -> {
            // Rows are deleted by SQL, the entities refer to each other.
            em.createNativeQuery("DELETE FROM DETACH_NODE_MANY").executeUpdate();
            em.createNativeQuery("UPDATE DETACHNODE SET REFERENCE_ID = NULL, BATCH_ID = NULL, JOINED_ID = NULL, "
                    + "ONE_ID = NULL, PARENT_ID = NULL, LINKED_ID = NULL").executeUpdate();
            em.createNativeQuery("DELETE FROM DETACHNODE").executeUpdate();
        });
        inTransaction(shared, em -> {
            Node target = new Node(2, null);
            Node root = new Node(1, null);
            Node joined = new Node(4, null);
            em.persist(joined);
            Node element = new Node(5, null);
            em.persist(element);
            root.link(target, joined, element);
            Node other = new Node(3, target);
            other.refer(root);
            em.persist(target);
            em.persist(root);
            em.persist(other);
            Node previous = target;
            for (int i = 0; i < CHAIN; i++) {
                previous = new Node(100 + i, previous);
                em.persist(previous);
            }
        });
        shared.getCache().evictAll();
    }

    @Test
    public void testReference() {
        both((em, root) -> assertDetached(em, root.getReference()));
    }

    @Test
    public void testBatch() {
        both((em, root) -> assertDetached(em, root.getBatch()));
    }

    @Test
    public void testBatchQuery() {
        for (EntityManagerFactory emf : new EntityManagerFactory[] { shared, isolated }) {
            inTransaction(emf, em -> {
                List<Node> nodes = em.createQuery("SELECT n FROM DetachNode n WHERE n.id IN (1, 3) ORDER BY n.id", Node.class)
                        .getResultList();
                em.detach(nodes.get(0));
                assertDetached(em, nodes.get(0).getBatch());
            });
        }
    }

    @Test
    public void testJoined() {
        both((em, root) -> assertDetached(em, root.getJoined()));
    }

    @Test
    public void testOneToOne() {
        both((em, root) -> assertDetached(em, root.getOne()));
    }

    @Test
    public void testInverseOneToOne() {
        both((em, root) -> assertDetached(em, root.getInverse()));
    }

    @Test
    public void testManyToMany() {
        both((em, root) -> assertDetached(em, root.getMany().iterator().next()));
    }

    @Test
    public void testCollectionsOfTarget() {
        both((em, root) -> {
            Node target = root.getReference();
            assertDetached(em, target.getChildren().get(0));
            assertDetached(em, target.getMap().values().iterator().next());
            assertEquals(Set.of(), ((UnitOfWorkImpl) em.unwrap(UnitOfWork.class)).getCloneMapping().keySet());
        });
    }

    @Test
    public void testReferenceOfElement() {
        for (EntityManagerFactory emf : new EntityManagerFactory[] { shared, isolated }) {
            inTransaction(emf, em -> {
                Node target = em.find(Node.class, 2);
                em.detach(target);
                Node other = target.getMap().get(3);
                assertDetached(em, other);
                assertDetached(em, other.getReference());
            });
        }
    }

    @Test
    public void testManyCollections() {
        for (EntityManagerFactory emf : new EntityManagerFactory[] { shared, isolated }) {
            inTransaction(emf, em -> {
                Node node = em.find(Node.class, 2);
                em.detach(node);
                for (int i = 0; i < CHAIN; i++) {
                    node = node.getMap().get(100 + i);
                    assertFalse("node " + i, em.contains(node));
                }
            });
        }
    }

    @Test
    public void testEmbedded() {
        both((em, root) -> assertDetached(em, root.getLinks().getLinked()));
    }

    @Test
    public void testEmbeddedLoaded() {
        inTransaction(shared, em -> {
            Node root = em.find(Node.class, 1);
            Node target = root.getLinks().getLinked();
            assertTrue(em.contains(target));
            em.detach(root);
            assertFalse(em.contains(target));
        });
    }

    @Test
    public void testManagedTarget() {
        for (EntityManagerFactory emf : new EntityManagerFactory[] { shared, isolated }) {
            for (boolean flush : new boolean[] { false, true }) {
                inTransaction(emf, em -> {
                    if (flush) {
                        em.createQuery("UPDATE DetachNode n SET n.name = 'x' WHERE n.id = 3").executeUpdate();
                    }
                    Node target = em.find(Node.class, 2);
                    Node root = em.find(Node.class, 1);
                    em.detach(root);
                    assertFalse(em.contains(target));
                    assertSame(target, root.getReference());
                    assertFalse(em.contains(target));
                });
            }
        }
    }

    @Test
    public void testSetReference() {
        both((em, root) -> {
            Node managed = em.find(Node.class, 3);
            root.setReference(managed);
            assertSame(managed, root.getReference());
            assertTrue(em.contains(managed));
        });
    }

    @Test
    public void testMergeUnread() {
        for (EntityManagerFactory emf : new EntityManagerFactory[] { shared, isolated }) {
            inTransaction(emf, em -> {
                Node root = em.find(Node.class, 1);
                em.detach(root);
                Node merged = em.merge(root);
                assertTrue(em.contains(merged.getReference()));
                em.detach(merged);
            });
        }
    }

    private interface Check {
        void check(EntityManager em, Node root);
    }

    private void both(Check check) {
        for (EntityManagerFactory emf : new EntityManagerFactory[] { shared, isolated }) {
            for (boolean flush : new boolean[] { false, true }) {
                inTransaction(emf, em -> {
                    if (flush) {
                        em.createQuery("UPDATE DetachNode n SET n.name = 'x' WHERE n.id = 3").executeUpdate();
                    }
                    Node root = em.find(Node.class, 1);
                    em.detach(root);
                    check.check(em, root);
                });
            }
        }
    }

    private static void assertDetached(EntityManager em, Node node) {
        assertFalse(em.contains(node));
        node.setName("lost");
        em.flush();
        assertEquals(0L, em.createQuery("SELECT COUNT(n) FROM DetachNode n WHERE n.name = 'lost'").getSingleResult());
    }

    private static void inTransaction(EntityManagerFactory emf, Consumer<EntityManager> work) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            work.accept(em);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Embeddable
    public static class Links {
        @ManyToOne(fetch = FetchType.LAZY, cascade = CascadeType.DETACH)
        @JoinColumn(name = "LINKED_ID")
        private Node linked;

        public Node getLinked() {
            return linked;
        }
    }

    @Entity(name = "DetachNode")
    public static class Node {
        @Id
        private int id;
        private String name;

        @Override
        public String toString() {
            return "node " + id;
        }

        @ManyToOne(fetch = FetchType.LAZY, cascade = CascadeType.DETACH)
        private Node reference;
        @ManyToOne(fetch = FetchType.LAZY, cascade = CascadeType.DETACH)
        @BatchFetch(BatchFetchType.EXISTS)
        private Node batch;
        @ManyToOne(fetch = FetchType.LAZY, cascade = CascadeType.DETACH)
        @JoinFetch(JoinFetchType.OUTER)
        private Node joined;
        @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.DETACH)
        private Node one;
        @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.DETACH, mappedBy = "one")
        private Node inverse;
        @ManyToOne(fetch = FetchType.LAZY)
        private Node parent;
        @OneToMany(cascade = CascadeType.DETACH, mappedBy = "parent")
        private List<Node> children = new ArrayList<>();
        @OneToMany(cascade = CascadeType.DETACH, mappedBy = "parent")
        @MapKey(name = "id")
        private Map<Integer, Node> map = new HashMap<>();
        @ManyToMany(cascade = CascadeType.DETACH)
        @JoinTable(name = "DETACH_NODE_MANY")
        private Set<Node> many = new HashSet<>();
        @Embedded
        private Links links;

        public Node() {
        }

        Node(int id, Node parent) {
            this.id = id;
            this.name = "node";
            this.parent = parent;
        }

        void link(Node target, Node joined, Node element) {
            this.reference = target;
            this.batch = target;
            this.joined = joined;
            this.one = target;
            this.many.add(element);
            this.links = new Links();
            this.links.linked = target;
        }

        void refer(Node target) {
            this.reference = target;
            this.batch = target;
            this.one = target;
        }

        public void setName(String name) {
            this.name = name;
        }

        public Node getReference() {
            return reference;
        }

        public void setReference(Node reference) {
            this.reference = reference;
        }

        public Node getBatch() {
            return batch;
        }

        public Node getJoined() {
            return joined;
        }

        public Node getOne() {
            return one;
        }

        public Node getInverse() {
            return inverse;
        }

        public List<Node> getChildren() {
            return children;
        }

        public Map<Integer, Node> getMap() {
            return map;
        }

        public Set<Node> getMany() {
            return many;
        }

        public Links getLinks() {
            return links;
        }
    }
}
