/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.test.locking;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.LockModeType;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PessimisticLockException;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.RollbackException;
import jakarta.persistence.Table;
import jakarta.persistence.TypedQuery;

import org.eclipse.persistence.internal.databaseaccess.Platform;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.locking.model.LockingDog;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * On MySQL and MariaDB, a query that doesn't get a row lock throws LockTimeoutException. Another connection holds the
 * lock. Only the statement is rolled back, so the transaction keeps its earlier work and can go on.
 * If the server has {@code innodb_rollback_on_timeout=ON}, error 1205 rolls back the whole transaction. The query then
 * throws PessimisticLockException, and the transaction can only be rolled back.
 */
@RunWith(EmfRunner.class)
public class TestLockTimeoutException {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {LockingDog.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @Emf(name = "lockTimeoutBatch", createTables = DDLGen.NONE, classes = {LockingDog.class}, properties = {
            @Property(name = "eclipselink.cache.shared.default", value = "false"),
            @Property(name = "eclipselink.jdbc.batch-writing", value = "JDBC")})
    private EntityManagerFactory batchEmf;

    @Emf(name = "lockTimeoutJoinTables", createTables = DDLGen.DROP_CREATE, classes = {LinkOwner.class, LinkTarget.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory linkEmf;

    @Emf(name = "lockTimeoutTagged", createTables = DDLGen.DROP_CREATE, classes = {Tagged.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory taggedEmf;

    private final int[] ids = new int[3];

    @Before
    public void setup() {
        Platform platform = emf.unwrap(JpaEntityManagerFactory.class).getDatabaseSession().getPlatform();
        Assume.assumeTrue("Tests the lock errors of MySQL and MariaDB", platform.isMySQL() || platform.isMariaDB());
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM LockingDog").executeUpdate();
            LockingDog[] dogs = {new LockingDog(), new LockingDog(), new LockingDog()};
            for (LockingDog dog : dogs) {
                em.persist(dog);
            }
            em.getTransaction().commit();
            for (int i = 0; i < ids.length; i++) {
                ids[i] = dogs[i].getId();
            }
        }
    }

    @Test
    public void testQueryNowait() {
        assertTransactionGoesOn(0);
    }

    @Test
    public void testQueryWaits() {
        assertTransactionGoesOn(null);
    }

    /** find() without a positive timeout throws PessimisticLockException on every platform, and marks the transaction for rollback. */
    @Test
    public void testFind() {
        withLockedRow(em -> {
            assertThrows(PessimisticLockException.class, () -> em.find(LockingDog.class, ids[0], LockModeType.PESSIMISTIC_WRITE));
            assertTrue(em.getTransaction().getRollbackOnly());
        });
    }

    /** find() with a positive timeout throws LockTimeoutException, unless the server has rolled back the transaction. */
    @Test
    public void testFindWithTimeout() {
        boolean rolledBack = rollsBackTransaction(1000);
        withLockedRow(em -> {
            rename(em, ids[1], "before");
            PersistenceException failure = assertThrows(PersistenceException.class, () -> em.find(LockingDog.class,
                    ids[0], LockModeType.PESSIMISTIC_WRITE, Map.of("jakarta.persistence.lock.timeout", 1000)));
            assertEquals(rolledBack ? PessimisticLockException.class : LockTimeoutException.class, failure.getClass());
            assertEquals(rolledBack, em.getTransaction().getRollbackOnly());
            if (!rolledBack) {
                em.getTransaction().commit();
            }
        });
        assertEquals(rolledBack ? null : "before", name(ids[1]));
    }

    /** The locking query first executes the pending batch. If the batch fails, its changes are lost, so the transaction can't go on. */
    @Test
    public void testPendingBatchFails() {
        assertPendingBatchFails(ids[0]);
        assertPendingBatchFails(ids[1], ids[0]);
    }

    private void assertPendingBatchFails(int... updated) {
        withLockedRow(batchEmf, em -> {
            for (int id : updated) {
                em.createQuery("UPDATE LockingDog d SET d.name = 'batch' WHERE d.id = :id").setParameter("id", id)
                        .setHint("eclipselink.jdbc.batch-writing", "true").executeUpdate();
            }
            assertThrows(PessimisticLockException.class, () -> em.find(LockingDog.class, ids[2],
                    LockModeType.PESSIMISTIC_WRITE, Map.of("jakarta.persistence.lock.timeout", 1000)));
            assertTrue(em.getTransaction().getRollbackOnly());
        });
        for (int id : updated) {
            assertNull(name(id));
        }
    }

    /** With the extended scope, the collection rows are locked by a second query. If it fails, the entity is only partly built. */
    @Test
    public void testExtendedScope() {
        try (EntityManager em = taggedEmf.createEntityManager()) {
            em.getTransaction().begin();
            em.createQuery("SELECT t FROM Tagged t", Tagged.class).getResultList().forEach(em::remove);
            em.flush();
            em.persist(new Tagged(1, "tag"));
            em.getTransaction().commit();
        }
        Map<String, Object> extended = Map.of("jakarta.persistence.lock.timeout", 1000,
                "jakarta.persistence.lock.scope", PessimisticLockScope.EXTENDED);
        try (EntityManager holder = taggedEmf.createEntityManager(); EntityManager em = taggedEmf.createEntityManager()) {
            holder.getTransaction().begin();
            em.getTransaction().begin();
            try {
                holder.createNativeQuery("SELECT TAG FROM LOCK_TAG WHERE TAGGED_ID = 1 FOR UPDATE").getResultList();
                em.createNativeQuery("SET SESSION innodb_lock_wait_timeout=1").executeUpdate();
                assertThrows(PessimisticLockException.class,
                        () -> em.find(Tagged.class, 1, LockModeType.PESSIMISTIC_WRITE, extended));
                assertTrue(em.getTransaction().getRollbackOnly());
            } finally {
                em.getTransaction().rollback();
                holder.getTransaction().rollback();
            }
        }
    }

    /**
     * The rows of a join table are locked by another query than the owner. If it fails, the owner is only partly built,
     * so the transaction can't go on. If it could, the same EntityManager would return the owner without its targets.
     */
    @Test
    public void testLockedJoinTable() {
        try (EntityManager em = linkEmf.createEntityManager()) {
            em.getTransaction().begin();
            em.createQuery("SELECT o FROM LinkOwner o", LinkOwner.class).getResultList().forEach(em::remove);
            em.flush();
            em.createQuery("DELETE FROM LinkTarget t").executeUpdate();
            LinkOwner owner = new LinkOwner(1);
            for (int i = 1; i <= 5; i++) {
                em.persist(new LinkTarget(i));
            }
            owner.eagerMany.add(em.find(LinkTarget.class, 1));
            owner.lazyMany.add(em.find(LinkTarget.class, 2));
            owner.eagerOneToMany.add(em.find(LinkTarget.class, 3));
            owner.eagerOne = em.find(LinkTarget.class, 4);
            owner.eagerMap.put("key", em.find(LinkTarget.class, 5));
            em.persist(owner);
            em.persist(new LinkOwner(2));
            em.getTransaction().commit();
        }
        List<String> wrong = new ArrayList<>();
        for (PessimisticLockScope scope : List.of(PessimisticLockScope.EXTENDED, PessimisticLockScope.FETCHED)) {
            for (String table : List.of("LINK_EAGER_MANY", "LINK_LAZY_MANY", "LINK_ONE_TO_MANY", "LINK_ONE", "LINK_MAP")) {
                for (String read : List.of("find", "query", "batch")) {
                    String failure = lockOwner(scope, table, read);
                    if (failure != null) {
                        wrong.add(scope + " " + table + " " + read + ": " + failure);
                    }
                }
            }
        }
        assertEquals("", String.join("\n", wrong));
    }

    private String lockOwner(PessimisticLockScope scope, String table, String read) {
        String outcome;
        try (EntityManager holder = linkEmf.createEntityManager(); EntityManager em = linkEmf.createEntityManager()) {
            holder.getTransaction().begin();
            em.getTransaction().begin();
            try {
                holder.createNativeQuery("SELECT OWNER_ID FROM " + table + " FOR UPDATE").getResultList();
                em.createNativeQuery("SET SESSION innodb_lock_wait_timeout=1").executeUpdate();
                em.createNativeQuery("UPDATE LINK_OWNER SET NAME = 'before' WHERE ID = 2").executeUpdate();
                try {
                    readOwner(em, scope, read);
                    outcome = "no failure";
                } catch (PersistenceException e) {
                    outcome = e.getClass().getSimpleName();
                }
                boolean rollbackOnly = em.getTransaction().getRollbackOnly();
                holder.getTransaction().rollback();
                if (rollbackOnly) {
                    return outcome.equals("PessimisticLockException") ? null : outcome + " with rollback";
                }
                LinkOwner owner = em.find(LinkOwner.class, 1);
                String links = Stream.of(owner.eagerMany, owner.lazyMany, owner.eagerOneToMany,
                        owner.eagerOne == null ? null : Set.of(owner.eagerOne), owner.eagerMap == null ? null : owner.eagerMap.values())
                        .map(targets -> targets == null ? "null" : String.valueOf(targets.size())).collect(Collectors.joining(" "));
                return links.equals("1 1 1 1 1") ? null : outcome + ", then the links are " + links;
            } finally {
                em.getTransaction().rollback();
                if (holder.getTransaction().isActive()) {
                    holder.getTransaction().rollback();
                }
            }
        }
    }

    private static void readOwner(EntityManager em, PessimisticLockScope scope, String read) {
        if (read.equals("find")) {
            em.find(LinkOwner.class, 1, LockModeType.PESSIMISTIC_WRITE, Map.of("jakarta.persistence.lock.timeout", 1000,
                    "jakarta.persistence.lock.scope", scope));
            return;
        }
        TypedQuery<LinkOwner> query = em.createQuery("SELECT o FROM LinkOwner o WHERE o.id = 1", LinkOwner.class)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .setHint("jakarta.persistence.lock.timeout", 1000)
                .setHint("jakarta.persistence.lock.scope", scope);
        if (read.equals("batch")) {
            for (String attribute : List.of("eagerMany", "lazyMany", "eagerOneToMany", "eagerOne", "eagerMap")) {
                query.setHint("eclipselink.batch", "o." + attribute);
            }
        }
        query.getResultList();
    }

    private void assertTransactionGoesOn(Integer timeout) {
        if (rollsBackTransaction(timeout)) {
            assertTransactionIsRolledBack(timeout);
            return;
        }
        withLockedRow(em -> {
            rename(em, ids[1], "before");
            assertThrows(LockTimeoutException.class, () -> lock(em, ids[0], timeout));
            assertFalse(em.getTransaction().getRollbackOnly());
            // the other rows can still be locked and changed
            assertEquals(1, lock(em, ids[2], timeout).size());
            rename(em, ids[2], "after");
            em.getTransaction().commit();
        });
        assertEquals("before", name(ids[1]));
        assertEquals("after", name(ids[2]));
    }

    // The server has undone the first update, so the second one must not be committed either
    private void assertTransactionIsRolledBack(Integer timeout) {
        withLockedRow(em -> {
            rename(em, ids[1], "before");
            assertThrows(PessimisticLockException.class, () -> lock(em, ids[0], timeout));
            assertTrue(em.getTransaction().getRollbackOnly());
            rename(em, ids[2], "after");
            assertThrows(RollbackException.class, () -> em.getTransaction().commit());
        });
        assertNull(name(ids[1]));
        assertNull(name(ids[2]));
    }

    private boolean rollsBackTransaction(Integer timeout) {
        // MySQL reports NOWAIT as 3572, which never rolls back the transaction
        boolean nowait = timeout != null && timeout == 0;
        if (nowait && emf.unwrap(JpaEntityManagerFactory.class).getDatabaseSession().getPlatform().isMySQL()) {
            return false;
        }
        try (EntityManager em = emf.createEntityManager()) {
            return ((Number) em.createNativeQuery("SELECT @@innodb_rollback_on_timeout").getSingleResult()).intValue() != 0;
        }
    }

    private Object name(int id) {
        try (EntityManager em = emf.createEntityManager()) {
            return em.createNativeQuery("SELECT NAME FROM LOCKINGDOG WHERE ID = " + id).getSingleResult();
        }
    }

    // Runs the work in a transaction, while another transaction has locked the first row
    private void withLockedRow(Consumer<EntityManager> work) {
        withLockedRow(emf, work);
    }

    private void withLockedRow(EntityManagerFactory factory, Consumer<EntityManager> work) {
        try (EntityManager holder = emf.createEntityManager(); EntityManager em = factory.createEntityManager()) {
            holder.getTransaction().begin();
            em.getTransaction().begin();
            try {
                assertEquals(1, lock(holder, ids[0], null).size());
                em.createNativeQuery("SET SESSION innodb_lock_wait_timeout=1").executeUpdate();
                work.accept(em);
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
                holder.getTransaction().rollback();
            }
        }
    }

    private static List<LockingDog> lock(EntityManager em, int id, Integer timeout) {
        TypedQuery<LockingDog> query = em.createQuery("SELECT d FROM LockingDog d WHERE d.id = :id", LockingDog.class)
                .setParameter("id", id).setLockMode(LockModeType.PESSIMISTIC_WRITE);
        if (timeout != null) {
            query.setHint("jakarta.persistence.lock.timeout", timeout);
        }
        return query.getResultList();
    }

    private static void rename(EntityManager em, int id, String name) {
        assertEquals(1, em.createNativeQuery("UPDATE LOCKINGDOG SET NAME = '" + name + "' WHERE ID = " + id).executeUpdate());
    }

    @Entity(name = "Tagged")
    @Table(name = "LOCK_TAGGED")
    public static class Tagged {
        @Id
        private int id;
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "LOCK_TAG", joinColumns = @JoinColumn(name = "TAGGED_ID"))
        @Column(name = "TAG")
        private Set<String> tags = new HashSet<>();

        public Tagged() {
        }

        Tagged(int id, String tag) {
            this.id = id;
            this.tags.add(tag);
        }
    }

    @Entity(name = "LinkTarget")
    @Table(name = "LINK_TARGET")
    public static class LinkTarget {
        @Id
        private int id;

        public LinkTarget() {
        }

        LinkTarget(int id) {
            this.id = id;
        }
    }

    @Entity(name = "LinkOwner")
    @Table(name = "LINK_OWNER")
    public static class LinkOwner {
        @Id
        private int id;

        private String name;

        @ManyToMany(fetch = FetchType.EAGER)
        @JoinTable(name = "LINK_EAGER_MANY", joinColumns = @JoinColumn(name = "OWNER_ID"),
                inverseJoinColumns = @JoinColumn(name = "TARGET_ID"))
        private Set<LinkTarget> eagerMany = new HashSet<>();

        @ManyToMany
        @JoinTable(name = "LINK_LAZY_MANY", joinColumns = @JoinColumn(name = "OWNER_ID"),
                inverseJoinColumns = @JoinColumn(name = "TARGET_ID"))
        private Set<LinkTarget> lazyMany = new HashSet<>();

        @OneToMany(fetch = FetchType.EAGER)
        @JoinTable(name = "LINK_ONE_TO_MANY", joinColumns = @JoinColumn(name = "OWNER_ID"),
                inverseJoinColumns = @JoinColumn(name = "TARGET_ID"))
        private Set<LinkTarget> eagerOneToMany = new HashSet<>();

        @OneToOne
        @JoinTable(name = "LINK_ONE", joinColumns = @JoinColumn(name = "OWNER_ID"),
                inverseJoinColumns = @JoinColumn(name = "TARGET_ID"))
        private LinkTarget eagerOne;

        @ManyToMany(fetch = FetchType.EAGER)
        @JoinTable(name = "LINK_MAP", joinColumns = @JoinColumn(name = "OWNER_ID"),
                inverseJoinColumns = @JoinColumn(name = "TARGET_ID"))
        @MapKeyColumn(name = "LINK_KEY")
        private Map<String, LinkTarget> eagerMap = new HashMap<>();

        public LinkOwner() {
        }

        LinkOwner(int id) {
            this.id = id;
        }
    }
}
