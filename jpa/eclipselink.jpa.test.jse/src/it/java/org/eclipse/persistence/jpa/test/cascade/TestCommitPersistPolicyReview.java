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

package org.eclipse.persistence.jpa.test.cascade;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.*;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(EmfRunner.class)
public class TestCommitPersistPolicyReview {
    private static final String POLICY = "eclipselink.persistence-context.commit-persist-policy";
    private static final String LEGACY = "eclipselink.persistence-context.commit-without-persist-rules";
    private static final String DISCOVER = "eclipselink.persistence-context.persist-on-commit";
    private static final AtomicInteger IDS = new AtomicInteger(100);

    @Entity(name="ReviewParent87") @Table(name="POLICY_PARENT")
    public static class Parent {
        @Id public int id;
        public String label;
        @OneToMany(cascade=CascadeType.PERSIST, fetch=FetchType.EAGER)
        @JoinColumn(name="OWNER_ID")
        public List<Child> children = new ArrayList<>();
        @OneToMany(fetch=FetchType.EAGER)
        @JoinColumn(name="HOLDER_ID")
        public List<Child> items = new ArrayList<>();
    }
    @Entity(name="ReviewChild87") @Table(name="POLICY_CHILD")
    public static class Child {
        @Id public int id;
        public String label;
    }

    @Embeddable
    public static class Details {
        @OneToMany(fetch=FetchType.EAGER)
        @JoinColumn(name="BOX_ID")
        public List<Child> targets = new ArrayList<>();
    }
    @Entity(name="ReviewBox87") @Table(name="POLICY_BOX")
    public static class Box {
        @Id public int id;
        @Embedded public Details details = new Details();
    }

    @Emf(name="review-commit-policy", createTables=DDLGen.DROP_CREATE, classes={Parent.class,Child.class,Box.class,Details.class},
        properties=@Property(name="eclipselink.weaving",value="false"))
    private EntityManagerFactory emf;

    private int seed(boolean cascade, boolean plain) {
        int id = IDS.incrementAndGet();
        emf.runInTransaction(em -> {
            Parent p = new Parent();
            p.id = id;
            p.label = "before";
            if (cascade || plain) {
                Child c = new Child();
                c.id = id;
                c.label = "before";
                em.persist(c);
                if (cascade) p.children.add(c);
                if (plain) p.items.add(c);
            }
            em.persist(p);
        });
        emf.getCache().evictAll();
        return id;
    }

    private boolean stored(int id) {
        try (EntityManager check = emf.createEntityManager()) {
            Number count = (Number) check.createNativeQuery("SELECT COUNT(*) FROM POLICY_CHILD WHERE ID = ?")
                    .setParameter(1,id).getSingleResult();
            return count.longValue() != 0;
        }
    }

    private static void rollback(EntityManager em) {
        if (em.getTransaction().isActive()) em.getTransaction().rollback();
    }

    // When Fail rejects an outstanding cascade reference at the first flush, the
    // later transaction is unnecessary. failCascade tests that rule separately.
    private boolean rejectedByFail(EntityManager em, String policy, RuntimeException ex, int id, boolean existed) {
        if (!"Fail".equals(policy) || !illegalState(ex)) return false;
        if (em.getTransaction().isActive()) assertTrue(em.getTransaction().getRollbackOnly());
        rollback(em);
        assertEquals("After rejection",existed,stored(id));
        return true;
    }

    private static boolean illegalState(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) if (t instanceof IllegalStateException) return true;
        return false;
    }

    private void expectRejection(Map<String,String> properties, boolean cascade, boolean plain, boolean edit) {
        int id = seed(cascade,plain);
        try (EntityManager em = emf.createEntityManager(properties)) {
            em.getTransaction().begin();
            try {
                Parent p = em.find(Parent.class,id);
                Child c = (cascade ? p.children : p.items).get(0);
                if (cascade && plain) assertSame(c,p.items.get(0));
                em.remove(c);
                if (edit) p.label = "edited";
                try {
                    em.flush();
                    em.getTransaction().commit();
                    fail("Commit succeeded, child in database = " + stored(id));
                } catch (RuntimeException expected) {
                    if (!illegalState(expected)) throw expected;
                    if (em.getTransaction().isActive()) assertTrue(em.getTransaction().getRollbackOnly());
                }
            } finally {
                rollback(em);
            }
        }
        assertTrue("Rejected write must roll back", stored(id));
    }

    private void expectRestore(Map<String,String> properties, boolean edit) {
        int id = seed(true,false);
        try (EntityManager em = emf.createEntityManager(properties)) {
            em.getTransaction().begin();
            try {
                Parent p = em.find(Parent.class,id);
                Child c = p.children.get(0);
                em.remove(c);
                if (edit) p.label = "edited";
                em.flush();
                boolean managed = em.contains(c);
                em.getTransaction().commit();
                assertTrue("After flush managed = " + managed + ", after commit stored = " + stored(id), managed && stored(id));
            } finally {
                rollback(em);
            }
        }
    }

    @Test public void defaultUntouched() { expectRestore(Map.of(),false); }
    @Test public void specUntouched() { expectRestore(Map.of(POLICY,"Spec"),false); }
    @Test public void specEdited() { expectRestore(Map.of(POLICY,"Spec"),true); }
    @Test public void specDangling() { expectRejection(Map.of(POLICY,"Spec"),false,true,false); }
    @Test public void specDanglingEdited() { expectRejection(Map.of(POLICY,"Spec"),false,true,true); }
    @Test public void failNonCascade() { expectRejection(Map.of(POLICY,"Fail"),false,true,false); }
    @Test public void failMixed() { expectRejection(Map.of(POLICY,"Fail"),true,true,false); }
    @Test public void failCascade() { expectRejection(Map.of(POLICY,"Fail"),true,false,true); }
    @Test public void failDisabledDiscovery() { expectRejection(Map.of(POLICY,"Fail",DISCOVER,"false"),false,true,false); }

    private void cancelNew(String policy, boolean repersist) {
        int id = seed(false,false);
        try (EntityManager em = emf.createEntityManager(Map.of(POLICY,policy))) {
            em.getTransaction().begin();
            try {
                Parent parent = em.find(Parent.class,id);
                Child c = new Child();
                c.id = id;
                em.persist(c);
                parent.children.add(c);
                em.remove(c);
                assertFalse(em.contains(c));
                if (repersist) em.persist(c);
                boolean managed;
                try {
                    em.flush();
                    managed = em.contains(c);
                    em.getTransaction().commit();
                } catch (RuntimeException ex) {
                    if (!repersist && rejectedByFail(em,policy,ex,id,false)) return;
                    throw ex;
                }
                assertEquals("After flush managed = " + managed + ", child in database",repersist,stored(id));
            } finally {
                rollback(em);
            }
        }
    }

    @Test public void explicitCancelBeforeFirstFlush() { cancelNew("Explicit",false); }
    @Test public void explicitRepersistNew() { cancelNew("Explicit",true); }
    @Test public void failCancelBeforeFirstFlush() { cancelNew("Fail",false); }
    @Test public void reachabilityCancelBeforeFirstFlush() { cancelNew("Reachability",false); }

    private void reuse(Map<String,String> properties, boolean flush, boolean sameTx, boolean editAgain, int count) {
        int id = seed(true,false);
        try (EntityManager em = emf.createEntityManager(properties)) {
            em.getTransaction().begin();
            try {
                Parent p = em.find(Parent.class,id);
                Child c = p.children.get(0);
                em.remove(c);
                try {
                    if (flush) em.flush();
                    if (sameTx) p.label = "first";
                    em.getTransaction().commit();
                } catch (RuntimeException ex) {
                    if (rejectedByFail(em,properties.get(POLICY),ex,id,true)) return;
                    throw ex;
                }
                assertFalse("Child present after delete transaction",stored(id));
                assertTrue("Parent is managed after commit",em.contains(p));
                for (int i = 1; i <= count; i++) {
                    em.getTransaction().begin();
                    if (editAgain) p.label = "round" + i;
                    em.getTransaction().commit();
                    assertFalse("Child reinserted by transaction " + (i+1), stored(id));
                }
            } finally {
                rollback(em);
            }
        }
    }
    @Test public void explicitDeleteOnce() { reuse(Map.of(POLICY,"Explicit"),false,true,false,0); }
    @Test public void explicitAfterFlush() { reuse(Map.of(POLICY,"Explicit"),true,false,true,1); }
    @Test public void explicitNoFlush() { reuse(Map.of(POLICY,"Explicit"),false,false,true,2); }
    @Test public void failNoEdits() { reuse(Map.of(POLICY,"Fail"),true,false,false,2); }
    @Test public void failAfterFlush() { reuse(Map.of(POLICY,"Fail"),true,false,true,1); }
    @Test public void reachabilityAfterFlush() { expectNativeBackupLimit(Map.of(POLICY,"Reachability")); }
    @Test public void legacyAfterFlush() { expectNativeBackupLimit(Map.of(LEGACY,"true")); }

    // Reachability after a flush still raises EclipseLink-6004. The old boolean does the same on master.
    private void expectNativeBackupLimit(Map<String,String> properties) {
        int id = seed(true,false);
        try (EntityManager em = emf.createEntityManager(properties)) {
            em.getTransaction().begin();
            try {
                Parent p = em.find(Parent.class,id);
                em.remove(p.children.get(0));
                em.flush();
                p.label = "first";
                try {
                    em.getTransaction().commit();
                    fail("Reachability after flush did not raise EclipseLink-6004");
                } catch (RuntimeException ex) {
                    if (!isBackupCloneError(ex)) {
                        throw ex;
                    }
                }
            } finally {
                rollback(em);
            }
        }
    }

    private static boolean isBackupCloneError(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.eclipse.persistence.exceptions.QueryException query
                    && query.getErrorCode() == org.eclipse.persistence.exceptions.QueryException.BACKUP_CLONE_IS_ORIGINAL_FROM_PARENT) {
                return true;
            }
        }
        return false;
    }
    @Test public void explicitSingleTransaction() { reuse(Map.of(POLICY,"Explicit"),true,true,false,0); }
    @Test public void explicitOverridesLegacy() { reuse(Map.of(POLICY,"Explicit",LEGACY,"true"),true,true,false,0); }
    @Test public void failCommitOnly() { reuse(Map.of(POLICY,"Fail"),false,false,false,2); }
    @Test public void explicitNoEdits() { reuse(Map.of(POLICY,"Explicit"),true,false,false,2); }
    @Test public void explicitRepersistExisting() { repersistExisting("Explicit"); }
    @Test public void failRepersistExisting() { repersistExisting("Fail"); }

    private void repersistExisting(String policy) {
        int id = seed(true,false);
        try (EntityManager em = emf.createEntityManager(Map.of(POLICY,policy))) {
            em.getTransaction().begin();
            Parent p = em.find(Parent.class,id);
            Child c = p.children.get(0);
            em.remove(c);
            em.persist(c);
            em.getTransaction().commit();
            assertTrue(stored(id));
        }
    }
    @Test public void failLinkedAgain() {
        int id = seed(false,true);
        try (EntityManager em = emf.createEntityManager(Map.of(POLICY,"Fail"))) {
            em.getTransaction().begin();
            Parent p = em.find(Parent.class,id);
            Child c = p.items.get(0);
            em.remove(c);
            em.persist(c);
            em.getTransaction().commit();
            assertTrue(stored(id));
        }
    }
    @Test public void failUnlinked() {
        int id = seed(false,true);
        try (EntityManager em = emf.createEntityManager(Map.of(POLICY,"Fail"))) {
            em.getTransaction().begin();
            Parent p = em.find(Parent.class,id);
            Child c = p.items.remove(0);
            em.remove(c);
            em.getTransaction().commit();
            assertFalse(stored(id));
        }
    }
    @Test public void failBothRemoved() {
        int id = seed(false,true);
        try (EntityManager em = emf.createEntityManager(Map.of(POLICY,"Fail"))) {
            em.getTransaction().begin();
            Parent p = em.find(Parent.class,id);
            em.remove(p.items.get(0));
            em.remove(p);
            em.getTransaction().commit();
            assertFalse(stored(id));
        }
    }

    private void embedded(boolean unlink) {
        int id = IDS.incrementAndGet();
        emf.runInTransaction(em -> {
            Box box = new Box();
            box.id = id;
            Child c = new Child();
            c.id = id;
            em.persist(c);
            box.details.targets.add(c);
            em.persist(box);
        });
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager(Map.of(POLICY,"Fail"))) {
            em.getTransaction().begin();
            try {
                Box box = em.find(Box.class,id);
                Child c = box.details.targets.get(0);
                assertTrue(em.contains(c));
                if (unlink) box.details.targets.remove(0);
                em.remove(c);
                try {
                    em.flush();
                    em.getTransaction().commit();
                    if (!unlink) fail("Commit succeeded, child in database = " + stored(id));
                } catch (RuntimeException expected) {
                    if (unlink || !illegalState(expected)) throw expected;
                    if (em.getTransaction().isActive()) assertTrue(em.getTransaction().getRollbackOnly());
                }
            } finally {
                rollback(em);
            }
        }
        assertEquals(!unlink,stored(id));
    }
    @Test public void failEmbedded() { embedded(false); }
    @Test public void failEmbeddedUnlinked() { embedded(true); }

    @Test public void explicitClearsReference() { clearsReference(true); }
    @Test public void explicitClearsPlainReference() { clearsReference(false); }

    private void clearsReference(boolean cascade) {
        int id = seed(cascade,!cascade);
        try (EntityManager em = emf.createEntityManager(Map.of(POLICY,"Explicit"))) {
            em.getTransaction().begin();
            Parent p = em.find(Parent.class,id);
            List<Child> refs = cascade ? p.children : p.items;
            em.remove(refs.get(0));
            em.getTransaction().commit();
            assertFalse(stored(id));
            assertTrue(em.contains(p));
            assertTrue("Deleted child remains in managed collection",(cascade ? p.children : p.items).isEmpty());
        }
    }
}

