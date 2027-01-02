/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.graphfetchoptions;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.queries.Cursor;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;

/** Selected objects keep the attributes of a load or fetch graph if the fetched relationships are locked too. */
@RunWith(EmfRunner.class)
public class TestLoadGraphResultLocks {

    @Emf(name = "load-graph-result-locks", createTables = DDLGen.DROP_CREATE,
            classes = {Parent.class, Child.class, Other.class},
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory emf;

    /** The kind of graph that the queries use. */
    private String graphHint;

    @Before
    public void seed() {
        emf.runInTransaction(manager -> {
            if (manager.find(Parent.class, 1) == null) {
                Parent top = parent(manager, 2, null);
                Parent parent = parent(manager, 1, top);
                Other other = new Other();
                other.id = 1;
                other.up = manager.find(Child.class, 10);
                other.parent = parent;
                manager.persist(other);
            }
        });
        emf.getCache().evictAll();
    }

    /** The children refer back to the selected object, so locking them reads it again. */
    @Test
    public void selectedRelationship() {
        assumeLockedJoins();
        inTransaction(manager -> assertChildren(2, query(manager,
                "SELECT u FROM LoadGraphParent p JOIN p.up u WHERE p.id = 1", Parent.class)));
    }

    @Test
    public void entityNextToOtherValues() {
        inTransaction(manager -> {
            Object[] row = query(manager, "SELECT p, p.id FROM LoadGraphParent p WHERE p.id = 1", Object[].class);
            assertChildren(1, (Parent) row[0]);
            assertEquals(1, row[1]);
        });
        inTransaction(manager -> assertChildren(1, query(manager,
                "SELECT p, p.id FROM LoadGraphParent p WHERE p.id = 1", Tuple.class).get(0, Parent.class)));
    }

    @Test
    public void entityInConstructorExpression() {
        inTransaction(manager -> {
            ParentRow row = query(manager, "SELECT NEW " + ParentRow.class.getName()
                    + "(p, p.id) FROM LoadGraphParent p WHERE p.id = 1", ParentRow.class);
            assertChildren(1, row.parent);
            assertEquals(1, row.id);
        });
    }

    @Test
    public void readOnlyQuery() {
        inTransaction(manager -> {
            Object[] row = lockingQuery(manager, "SELECT p, p.id FROM LoadGraphParent p WHERE p.id = 1", Object[].class)
                    .setHint(QueryHints.READ_ONLY, true).getSingleResult();
            assertChildren(1, (Parent) row[0]);
        });
    }

    @Test
    public void cursor() {
        inTransaction(manager -> {
            TypedQuery<?> query = lockingQuery(manager, "SELECT p, p.id FROM LoadGraphParent p WHERE p.id = 1", Object[].class);
            Cursor cursor = (Cursor) query.setHint(QueryHints.CURSOR, true).getSingleResult();
            try {
                assertChildren(1, (Parent) ((Object[]) cursor.nextElement())[0]);
            } finally {
                cursor.close();
            }
        });
    }

    /** The other entity has an attribute of the same name, and it is not part of the graph. */
    @Test
    public void attributeOfSameName() {
        assumeLockedJoins();
        inTransaction(manager -> {
            EntityGraph<Parent> graph = manager.createEntityGraph(Parent.class);
            graph.addSubgraph("up").addAttributeNodes("children");
            Object[] row = manager.createQuery("SELECT o, p FROM LoadGraphOther o JOIN o.parent p", Object[].class)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .setHint(QueryHints.PESSIMISTIC_LOCK_SCOPE, PessimisticLockScope.FETCHED)
                    .setHint(graphHint, graph).getSingleResult();
            assertEquals(10, ((Other) row[0]).up.id);
            assertChildren(2, ((Parent) row[1]).up);
        });
    }

    private void assumeLockedJoins() {
        assumeFalse("Derby does not support FOR UPDATE with joins",
                emf.unwrap(JpaEntityManagerFactory.class).getDatabaseSession().getPlatform().isDerby());
    }

    private void inTransaction(Consumer<EntityManager> test) {
        for (String hint : List.of(QueryHints.JPA_LOAD_GRAPH, QueryHints.JPA_FETCH_GRAPH)) {
            graphHint = hint;
            runInTransaction(test);
        }
    }

    private void runInTransaction(Consumer<EntityManager> test) {
        emf.getCache().evictAll();
        try (EntityManager manager = emf.createEntityManager()) {
            manager.getTransaction().begin();
            try {
                test.accept(manager);
            } finally {
                manager.getTransaction().rollback();
            }
        }
    }

    private <T> T query(EntityManager manager, String jpql, Class<T> type) {
        return lockingQuery(manager, jpql, type).getSingleResult();
    }

    private <T> TypedQuery<T> lockingQuery(EntityManager manager, String jpql, Class<T> type) {
        EntityGraph<Parent> graph = manager.createEntityGraph(Parent.class);
        graph.addAttributeNodes("children");
        return manager.createQuery(jpql, type).setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .setHint(QueryHints.PESSIMISTIC_LOCK_SCOPE, PessimisticLockScope.FETCHED)
                .setHint(graphHint, graph);
    }

    private void assertChildren(int id, Parent parent) {
        assertEquals(id, parent.id);
        assertTrue(emf.getPersistenceUnitUtil().isLoaded(parent, "children"));
        assertEquals(List.of(id * 5), parent.children.stream().map(child -> child.id).toList());
    }

    private static Parent parent(EntityManager manager, int id, Parent up) {
        Parent parent = new Parent();
        parent.id = id;
        parent.up = up;
        manager.persist(parent);
        Child child = new Child();
        child.id = id * 5;
        child.parent = parent;
        parent.children.add(child);
        manager.persist(child);
        return parent;
    }

    public static class ParentRow {
        private final Parent parent;
        private final int id;

        public ParentRow(Parent parent, int id) {
            this.parent = parent;
            this.id = id;
        }
    }

    @Entity(name = "LoadGraphParent")
    @Table(name = "JPA_LOAD_GRAPH_PARENT")
    public static class Parent {
        @Id
        private int id;
        @ManyToOne(fetch = FetchType.LAZY)
        private Parent up;
        @OneToMany(mappedBy = "parent")
        private List<Child> children = new ArrayList<>();
    }

    @Entity(name = "LoadGraphChild")
    @Table(name = "JPA_LOAD_GRAPH_CHILD")
    public static class Child {
        @Id
        private int id;
        @ManyToOne
        private Parent parent;
    }

    @Entity(name = "LoadGraphOther")
    @Table(name = "JPA_LOAD_GRAPH_OTHER")
    public static class Other {
        @Id
        private int id;
        @ManyToOne
        private Child up;
        @ManyToOne(fetch = FetchType.LAZY)
        private Parent parent;
    }
}
