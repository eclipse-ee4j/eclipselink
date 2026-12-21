/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.jpa.test.cache;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Merging a protected owner must not insert a new child that lives in a class
 * embeddable nested inside a record when the relationship does not cascade.
 */
@RunWith(EmfRunner.class)
public class TestProtectedRecordMerge {
    @Entity(name = "RecordMergeChild")
    @Table(name = "RECORD_MERGE_CHILD")
    public static class Child {
        @Id
        @GeneratedValue
        public Integer id;
        public String label;
    }

    @Embeddable
    public record Tag(String code) {
    }

    @Embeddable
    public static class Details {
        public String note;

        @Embedded
        public Tag tag;

        @ManyToOne
        @JoinColumn(name = "CHILD_ID")
        public Child child;

        @OneToOne
        @JoinColumn(name = "SINGLE_CHILD_ID")
        public Child singleChild;
    }

    @Embeddable
    public record Payload(@Embedded Details details, @ManyToOne @JoinColumn(name = "DIRECT_CHILD_ID") Child direct) {
    }

    @Entity(name = "RecordMergeOwner")
    @Table(name = "RECORD_MERGE_OWNER")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Owner {
        @Id
        public int id;
        @Embedded
        public Payload payload;
    }

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {Owner.class, Child.class, Payload.class, Details.class, Tag.class})
    private EntityManagerFactory emf;

    @Test
    public void persistingOwnerKeepsNestedRecord() {
        clearRows();
        emf.runInTransaction(em -> em.persist(ownerWithTag(11)));
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("initial", em.createNativeQuery("SELECT NOTE FROM RECORD_MERGE_OWNER WHERE ID = 11", String.class).getSingleResult());
            Assert.assertEquals("alpha", em.createNativeQuery("SELECT CODE FROM RECORD_MERGE_OWNER WHERE ID = 11", String.class).getSingleResult());
        }
    }

    @Test
    public void mergingOwnerWithNestedRecordDoesNotInsertNewChild() {
        clearRows();
        emf.runInTransaction(em -> em.persist(ownerWithTag(13)));
        Owner owner;
        try (EntityManager em = emf.createEntityManager()) {
            owner = em.find(Owner.class, 13);
        }
        owner.payload.details().child = newChild("never persisted");
        emf.runInTransaction(em -> em.merge(owner));
        assertNoChildren();
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("alpha", em.find(Owner.class, 13).payload.details().tag.code());
        }
    }

    @Test
    public void mergingOwnerDoesNotInsertNewManyToOneTarget() {
        Owner owner = detachedOwner(false);
        owner.payload.details().child = newChild("never persisted");
        emf.runInTransaction(em -> em.merge(owner));
        assertNoChildren();
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertNull(em.find(Owner.class, 1).payload.details().child);
        }
    }

    @Test
    public void mergingOwnerDoesNotInsertNewOneToOneTarget() {
        Owner owner = detachedOwner(false);
        owner.payload.details().singleChild = newChild("never persisted");
        emf.runInTransaction(em -> em.merge(owner));
        assertNoChildren();
    }

    @Test
    public void mergingOwnerDoesNotInsertDirectRecordTarget() {
        Owner owner = detachedOwner(false);
        owner.payload = new Payload(owner.payload.details(), newChild("direct"));
        emf.runInTransaction(em -> em.merge(owner));
        assertNoChildren();
    }

    @Test
    public void mergingOwnerDoesNotUpdateExistingChild() {
        Owner owner = detachedOwner(true);
        owner.payload.details().child.label = "detached edit";
        emf.runInTransaction(em -> em.merge(owner));
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("original", em.find(Owner.class, 1).payload.details().child.label);
        }
    }

    private void clearRows() {
        emf.runInTransaction(em -> {
            em.createQuery("DELETE FROM RecordMergeOwner").executeUpdate();
            em.createQuery("DELETE FROM RecordMergeChild").executeUpdate();
        });
        emf.getCache().evictAll();
    }

    private Owner detachedOwner(boolean withChild) {
        clearRows();
        emf.runInTransaction(em -> {
            Details details = new Details();
            details.note = "initial";
            if (withChild) {
                details.child = newChild("original");
                em.persist(details.child);
            }
            Owner owner = new Owner();
            owner.id = 1;
            owner.payload = new Payload(details, null);
            em.persist(owner);
        });
        try (EntityManager em = emf.createEntityManager()) {
            return em.find(Owner.class, 1);
        }
    }

    private static Owner ownerWithTag(int id) {
        Details details = new Details();
        details.note = "initial";
        details.tag = new Tag("alpha");
        Owner owner = new Owner();
        owner.id = id;
        owner.payload = new Payload(details, null);
        return owner;
    }

    private static Child newChild(String label) {
        Child child = new Child();
        child.label = label;
        return child;
    }

    private void assertNoChildren() {
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals(0L, childCount(em));
        }
    }

    private static long childCount(EntityManager em) {
        return em.createQuery("SELECT COUNT(c) FROM RecordMergeChild c", Long.class).getSingleResult();
    }
}
