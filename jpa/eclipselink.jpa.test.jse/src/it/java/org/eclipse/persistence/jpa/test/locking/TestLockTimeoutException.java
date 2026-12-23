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

import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.LockModeType;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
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
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * On MySQL and MariaDB, a query that doesn't get a row lock throws LockTimeoutException. Another connection holds the
 * lock. Only the statement is rolled back, so the transaction keeps its earlier work and can go on.
 */
@RunWith(EmfRunner.class)
public class TestLockTimeoutException {

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {LockingDog.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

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

    private void assertTransactionGoesOn(Integer timeout) {
        withLockedRow(em -> {
            rename(em, ids[1], "before");
            assertThrows(LockTimeoutException.class, () -> lock(em, ids[0], timeout));
            assertFalse(em.getTransaction().getRollbackOnly());
            // the other rows can still be locked and changed
            assertEquals(1, lock(em, ids[2], timeout).size());
            rename(em, ids[2], "after");
            em.getTransaction().commit();
        });
        try (EntityManager em = emf.createEntityManager()) {
            assertEquals("before", em.createNativeQuery("SELECT NAME FROM LOCKINGDOG WHERE ID = " + ids[1]).getSingleResult());
            assertEquals("after", em.createNativeQuery("SELECT NAME FROM LOCKINGDOG WHERE ID = " + ids[2]).getSingleResult());
        }
    }

    // Runs the work in a transaction, while another transaction has locked the first row
    private void withLockedRow(Consumer<EntityManager> work) {
        try (EntityManager holder = emf.createEntityManager(); EntityManager em = emf.createEntityManager()) {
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
}
