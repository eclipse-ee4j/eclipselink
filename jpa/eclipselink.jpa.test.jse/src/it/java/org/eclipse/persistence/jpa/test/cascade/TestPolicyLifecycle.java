/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation.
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

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import jakarta.persistence.*;
import org.eclipse.persistence.jpa.test.framework.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import org.eclipse.persistence.jpa.test.cascade.TestExplicitDelete.BidirectionalParent;
import org.eclipse.persistence.jpa.test.cascade.TestExplicitDelete.Pointer;
import org.eclipse.persistence.jpa.test.cascade.TestExplicitDelete.Target;
import org.eclipse.persistence.jpa.test.cascade.TestExplicitDelete.BidirectionalChild;
import org.eclipse.persistence.jpa.test.cascade.TestCommitPersistPolicyReview.Parent;
import org.eclipse.persistence.jpa.test.cascade.TestCommitPersistPolicyReview.Child;

@RunWith(EmfRunner.class)
public class TestPolicyLifecycle {
    private static final String POLICY = "eclipselink.persistence-context.commit-persist-policy";
    private static final AtomicInteger IDS = new AtomicInteger(1000);

    @Entity(name="OtherOwner87") @Table(name="POLICY_OTHER_OWNER")
    public static class OtherOwner {
        @Id public int id;
        public String label;
        // Same attribute name as BidirectionalChild.parent but an unrelated association.
        @ManyToOne(cascade=CascadeType.PERSIST)
        @JoinColumn(name="GUARDIAN_ID", foreignKey=@ForeignKey(ConstraintMode.NO_CONSTRAINT))
        public BidirectionalParent parent;
    }
    @Emf(name="policy-lifecycle", createTables=DDLGen.DROP_CREATE,
            classes={BidirectionalParent.class,BidirectionalChild.class,Parent.class,Child.class,OtherOwner.class,RecordOwner.class,Link.class,Pointer.class,Target.class,Node.class},
            properties=@Property(name="eclipselink.weaving",value="false"))
    private EntityManagerFactory emf;

    private int count(String table, int id) {
        try (EntityManager verify = emf.createEntityManager()) {
            return ((Number)verify.createNativeQuery("SELECT COUNT(*) FROM "+table+" WHERE ID = ?")
                    .setParameter(1,id).getSingleResult()).intValue();
        }
    }
    private static void rollback(EntityManager em) {
        if (em.getTransaction().isActive()) em.getTransaction().rollback();
    }
    private static boolean rejected(Throwable e) {
        for (;e!=null;e=e.getCause()) if(e instanceof IllegalStateException) return true;
        return false;
    }
    private int seedPair() {
        int id=IDS.incrementAndGet();
        emf.runInTransaction(em -> {
            var p = new BidirectionalParent(); p.id=id;
            var c = new BidirectionalChild(); c.id=id;
            c.parent=p; p.children.add(c); em.persist(p);
        });
        emf.getCache().evictAll();
        return id;
    }
    private void reuse(String policy, boolean unlink, boolean flush) {
        int id=seedPair();
        try (EntityManager em = emf.createEntityManager(policy.isEmpty()?Map.of():Map.of(POLICY,policy))) {
            em.getTransaction().begin();
            BidirectionalParent parent=em.find(BidirectionalParent.class,id);
            BidirectionalChild child=parent.children.get(0);
            assertSame(parent,child.parent);
            if(unlink) {parent.children.clear(); child.parent=null;}
            em.remove(child);
            try {
                if(flush) em.flush();
                em.getTransaction().commit();
            } catch (RuntimeException e) {
                if(!unlink && policy.equals("Fail") && rejected(e)) { rollback(em); return; }
                throw e;
            }
            int before=count("EXPLICIT_BI_CHILD",id);
            assertTrue(em.contains(parent));
            em.getTransaction().begin();
            em.getTransaction().commit();
            int second=count("EXPLICIT_BI_CHILD",id);
            em.getTransaction().begin();
            em.getTransaction().commit();
            int third=count("EXPLICIT_BI_CHILD",id);
            if (unlink || "Explicit".equals(policy)) assertEquals(0, before);
            assertEquals("First empty transaction changed the row count",before,second);
            assertEquals("Second empty transaction changed the row count",before,third);
        }
    }
    @Test public void defaultReuse() { reuse("",false,true); }
    @Test public void defaultNoFlush() { reuse("",false,false); }
    @Test public void failReuse() { reuse("Fail",false,true); }
    @Test public void explicitReuse() { reuse("Explicit",false,true); }
    @Test public void defaultUnlinked() { reuse("",true,true); }

    private void removeParent(String policy) {
        int id=seedPair();
        try (EntityManager em = emf.createEntityManager(Map.of(POLICY,policy))) {
            em.getTransaction().begin();
            var c=em.find(BidirectionalChild.class,id);
            assertNotNull(c.parent);
            em.remove(c.parent);
            try {
                em.flush();
                em.getTransaction().commit();
                fail("Committed dangling owning @ManyToOne, parent rows="+count("EXPLICIT_BI_PARENT",id)
                        +", child rows="+count("EXPLICIT_BI_CHILD",id));
            } catch(RuntimeException e) {
                if(!rejected(e)) throw e;
            } finally { rollback(em); }
        }
    }
    @Test public void failOwningManyToOne() { removeParent("Fail"); }

    @Test public void unrelatedMappingSameName() {
        int id=IDS.incrementAndGet();
        emf.runInTransaction(em -> {
            var owner=new OtherOwner(); owner.id=id;
            owner.parent=new BidirectionalParent(); owner.parent.id=id; em.persist(owner);
        });
        emf.getCache().evictAll();
        try (EntityManager em=emf.createEntityManager()) {
            em.getTransaction().begin();
            OtherOwner owner=em.find(OtherOwner.class,id);
            assertTrue(owner.parent.children.isEmpty());
            em.remove(owner.parent);
            owner.label="edited";
            em.flush();
            em.getTransaction().commit();
            assertEquals("Cascade persist on an unrelated owning association",1,count("EXPLICIT_BI_PARENT",id));
        }
    }
    @Embeddable
    public record Link(@Column(name="LINK_LABEL") String label,
            @ManyToOne(fetch=FetchType.EAGER) @JoinColumn(name="CHILD_ID",foreignKey=@ForeignKey(ConstraintMode.NO_CONSTRAINT)) Child child) {}
    @Entity(name="RecordOwner87") @Table(name="POLICY_RECORD_OWNER")
    public static class RecordOwner {
        @Id public int id;
        @Embedded public Link link;
    }
    @Test public void explicitRecordCommit() {
        // Use the same no-FK model as Pointer. Some schema generators add a constraint for an embedded record.
        emf.runInTransaction(em -> {
            em.createNativeQuery("DROP TABLE POLICY_RECORD_OWNER").executeUpdate();
            em.createNativeQuery("CREATE TABLE POLICY_RECORD_OWNER (ID INTEGER NOT NULL PRIMARY KEY, LINK_LABEL VARCHAR(40), CHILD_ID INTEGER)").executeUpdate();
        });
        int id=IDS.incrementAndGet();
        emf.runInTransaction(em -> {
            var c=new Child(); c.id=id; em.persist(c);
            var holder=new RecordOwner(); holder.id=id;
            holder.link=new Link("before",c); em.persist(holder);
        });
        emf.getCache().evictAll();
        try (var em=emf.createEntityManager(Map.of(POLICY,"Explicit"))) {
            em.getTransaction().begin();
            var holder=em.find(RecordOwner.class,id);
            assertNotNull(holder.link.child());
            em.remove(holder.link.child());
            try { em.getTransaction().commit(); }
            catch (RuntimeException ex) {
                throw new AssertionError("commit reported "+ex.getClass().getSimpleName()
                        +", actual child rows="+count("POLICY_CHILD",id),ex);
            }
            assertEquals(0,count("POLICY_CHILD",id));
            assertNull("The managed record still references the deleted child",holder.link.child());
        }
    }
    private int seed() {
        int id=IDS.incrementAndGet();
        emf.runInTransaction(em -> { var p=new Parent(); p.id=id; em.persist(p); });
        emf.getCache().evictAll();
        return id;
    }
    private void cancelled(String policy) {
        int id=seed();
        try(var em=emf.createEntityManager(Map.of(POLICY,policy))) {
            em.getTransaction().begin();
            try {
                var p=em.find(Parent.class,id);
                var c=new Child(); c.id=id; em.persist(c); p.children.add(c); em.remove(c);
                try { em.flush(); em.getTransaction().commit(); }
                catch(RuntimeException e) {
                    if("Fail".equals(policy) && rejected(e)) return;
                    throw e;
                }
                assertEquals(0,count("POLICY_CHILD",id));
                if ("Fail".equals(policy)) fail("Commit accepted the still-linked cancelled child");
                assertTrue("Cancelled child still in managed collection",p.children.isEmpty());
            } finally { rollback(em); }
        }
    }
    @Test public void explicitCancelled() { cancelled("Explicit"); }
    @Test public void failCancelled() { cancelled("Fail"); }

    @Test public void cancelledThenCleared() {
        int id=seed();
        try (var em=emf.createEntityManager(Map.of(POLICY,"Explicit"))) {
            em.getTransaction().begin();
            var c=new Child(); c.id=id;
            em.persist(c); em.remove(c);
            em.clear();
            var p=em.find(Parent.class,id); p.children.add(c);
            em.getTransaction().commit();
            assertEquals("Cascade after clear",1,count("POLICY_CHILD",id));
        }
    }
    @Test public void cancelledThenNextTransaction() {
        int id=seed();
        try (var em=emf.createEntityManager(Map.of(POLICY,"Explicit"))) {
            em.getTransaction().begin();
            var c=new Child(); c.id=id; em.persist(c); em.remove(c);
            em.getTransaction().commit();
            assertEquals(0,count("POLICY_CHILD",id));
            em.getTransaction().begin();
            var p=em.find(Parent.class,id); p.children.add(c);
            em.getTransaction().commit();
            assertEquals("Cascade in a later transaction",1,count("POLICY_CHILD",id));
        }
    }
    @Test public void mixedReferences() {
        int id=IDS.incrementAndGet(), id2=IDS.incrementAndGet();
        emf.runInTransaction(em -> {
            var c=new Child(); c.id=id; em.persist(c);
            var a=new Parent(); a.id=id; a.children.add(c); em.persist(a);
            var b=new Parent(); b.id=id2; b.items.add(c); em.persist(b);
        });
        emf.getCache().evictAll();
        int restored=0, rejected=0;
        for(int trial=0;trial<40;trial++) {
            try (var em=emf.createEntityManager()) {
                em.getTransaction().begin();
                try {
                    Parent a=em.find(Parent.class,id), b=em.find(Parent.class,id2);
                    var c=a.children.get(0);
                    assertSame(c,b.items.get(0));
                    a.label="edited"; b.label="edited";
                    em.remove(c);
                    try { em.flush(); if(em.contains(c)) restored++; }
                    catch(RuntimeException e) { if(!rejected(e)) throw e; rejected++; }
                } finally { rollback(em); }
            }
        }
        assertTrue("Same graph and operations have two outcomes",restored==0 || rejected==0);
    }
    @Test public void explicitNoUnrequestedWrite() {
        int id=IDS.incrementAndGet(), newer=IDS.incrementAndGet();
        emf.runInTransaction(em -> {
            var one=new Target(); one.id=id; em.persist(one);
            var two=new Target(); two.id=newer; em.persist(two);
            var owner=new Pointer(); owner.id=id; owner.target=one; em.persist(owner);
        });
        emf.getCache().evictAll();
        try (var em=emf.createEntityManager(Map.of(POLICY,"Explicit"))) {
            em.getTransaction().begin();
            var p=em.find(Pointer.class,id);
            em.remove(p.target);
            em.getTransaction().commit();
            assertEquals(0,count("EXPLICIT_TARGET",id));
            emf.runInTransaction(other -> assertEquals(1,other.createNativeQuery(
                    "UPDATE EXPLICIT_POINTER SET TARGET_ID = ? WHERE ID = ?")
                    .setParameter(1,newer).setParameter(2,id).executeUpdate()));
            try (var read=emf.createEntityManager()) {
                Number updated=(Number) read.createNativeQuery("SELECT COUNT(*) FROM EXPLICIT_POINTER WHERE ID = ? AND TARGET_ID = ?")
                        .setParameter(1,id).setParameter(2,newer).getSingleResult();
                assertEquals("Control, other transaction committed its link",1,updated.intValue());
            }
            em.getTransaction().begin();
            em.getTransaction().commit();
            try (var read=emf.createEntityManager()) {
                Number surviving=(Number) read.createNativeQuery("SELECT COUNT(*) FROM EXPLICIT_POINTER WHERE ID = ? AND TARGET_ID = ?")
                        .setParameter(1,id).setParameter(2,newer).getSingleResult();
                assertEquals("Empty transaction overwrote a committed link",1,surviving.intValue());
            }
        }
    }
    @Test public void explicitRepersistAfterFlush() {
        int id=IDS.incrementAndGet();
        emf.runInTransaction(em -> {
            var p=new Parent(); p.id=id;
            var c=new Child(); c.id=id; p.children.add(c); em.persist(p);
        });
        emf.getCache().evictAll();
        try(var em=emf.createEntityManager(Map.of(POLICY,"Explicit"))) {
            em.getTransaction().begin();
            var p=em.find(Parent.class,id);
            var c=p.children.get(0); em.remove(c); em.flush();
            boolean kept=p.children.contains(c);
            em.persist(c); em.getTransaction().commit();
            assertEquals(1,count("POLICY_CHILD",id));
            assertTrue("Flush prematurely cleared the managed collection",kept);
            assertTrue("Re-persist lost the object in memory",p.children.contains(c));
        }
    }
    @Test public void switchingPolicyAfterCancel() {
        int id=seed();
        try (var em=emf.createEntityManager(Map.of(POLICY,"Explicit"))) {
            em.getTransaction().begin();
            var c=new Child(); c.id=id; em.persist(c); em.remove(c);
            em.getTransaction().commit();
            assertEquals(0,count("POLICY_CHILD",id));
            em.setProperty(POLICY,"Spec");
            em.getTransaction().begin();
            var p=em.find(Parent.class,id); p.children.add(c);
            em.getTransaction().commit();
            assertEquals("Spec must cascade persist after the earlier cancellation",1,count("POLICY_CHILD",id));
        }
    }
    @Entity(name="Node87") @Table(name="POLICY_NODE")
    public static class Node {
        @Id public int id;
        @ManyToOne(cascade=CascadeType.PERSIST, fetch=FetchType.EAGER)
        @JoinColumn(name="PREVIOUS_ID")
        public Node previous;
        @OneToMany(mappedBy="previous",cascade=CascadeType.PERSIST,fetch=FetchType.EAGER)
        public List<Node> successors=new ArrayList<>();
    }
    @Test public void newlyAssignedOwningLink() {
        int id=IDS.incrementAndGet(), id2=IDS.incrementAndGet();
        emf.runInTransaction(em -> {var n=new Node(); n.id=id; em.persist(n);});
        emf.getCache().evictAll();
        try(var em=emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                Node n=em.find(Node.class,id);
                var other=new Node(); other.id=id2; em.persist(other);
                em.remove(n);
                other.previous=n; n.successors.add(other);
                em.flush();
                assertTrue("The owning side cascades persist to the removed node", em.contains(n));
                em.getTransaction().commit();
            } finally {rollback(em);}
        }
        assertEquals(1,count("POLICY_NODE",id));
        assertEquals(1,count("POLICY_NODE",id2));
    }
}
