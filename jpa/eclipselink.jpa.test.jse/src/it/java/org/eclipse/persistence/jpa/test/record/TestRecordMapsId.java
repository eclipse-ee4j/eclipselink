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

package org.eclipse.persistence.jpa.test.record;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

/**
 * {@code @MapsId} into a component of a record id. The components are final, so the id has to be replaced.
 */
@RunWith(EmfRunner.class)
public class TestRecordMapsId {

    @Entity(name = "RecOwner")
    @Table(name = "REC_MI_OWNER")
    public static class Owner {
        @Id
        @GeneratedValue
        private long id;
    }

    /** The mapped component is a primitive. */
    @Embeddable
    public record BadgeKey(@Column(name = "OWNER_ID") long owner, String kind) {
    }

    @Entity(name = "RecBadge")
    @Table(name = "REC_MI_BADGE")
    public static class Badge {
        @EmbeddedId
        private BadgeKey id;
        @MapsId("owner")
        @ManyToOne(cascade = CascadeType.PERSIST)
        @JoinColumn(name = "OWNER_ID")
        private Owner owner;
    }

    @Embeddable
    public record PairKey(@Column(name = "FIRST_ID") Long first, @Column(name = "SECOND_ID") Long second) {
    }

    /** Every component of the id is derived. */
    @Entity(name = "RecPair")
    @Table(name = "REC_MI_PAIR")
    public static class Pair {
        @EmbeddedId
        private PairKey id;
        @MapsId("first")
        @ManyToOne
        @JoinColumn(name = "FIRST_ID")
        private Owner first;
        @MapsId("second")
        @ManyToOne
        @JoinColumn(name = "SECOND_ID")
        private Owner second;
    }

    @Embeddable
    public record StampKey(BadgeKey badge, @Column(name = "STAMP_NO") int stampNo) {
    }

    /** The parent has a record id, one component of which is derived as well. */
    @Entity(name = "RecStamp")
    @Table(name = "REC_MI_STAMP")
    public static class Stamp {
        @EmbeddedId
        private StampKey id;
        @MapsId("badge")
        @ManyToOne
        @JoinColumn(name = "OWNER_ID", referencedColumnName = "OWNER_ID")
        @JoinColumn(name = "KIND", referencedColumnName = "KIND")
        private Badge badge;
    }

    @Emf(name = "recordMapsId", createTables = DDLGen.DROP_CREATE, classes = {Owner.class, Badge.class, BadgeKey.class,
            Pair.class, PairKey.class, Stamp.class, StampKey.class})
    private EntityManagerFactory emf;

    @Test
    public void testOtherComponentsAreKept() {
        long owner = owner();
        emf.runInTransaction(em -> {
            Badge badge = new Badge();
            badge.id = new BadgeKey(0, "gold");
            badge.owner = em.find(Owner.class, owner);
            em.persist(badge);
        });
        assertBadge(new BadgeKey(owner, "gold"));
    }

    @Test
    public void testIdThatIsSetAlreadyIsKept() {
        long owner = owner();
        BadgeKey key = new BadgeKey(owner, "silver");
        emf.runInTransaction(em -> {
            Badge badge = new Badge();
            badge.id = key;
            badge.owner = em.find(Owner.class, owner);
            em.persist(badge);
            em.flush();
            assertSame(key, badge.id);
        });
        assertBadge(key);
    }

    /** The id of the parent is generated in the same transaction. */
    @Test
    public void testNewParent() {
        Badge badge = new Badge();
        badge.id = new BadgeKey(0, "new");
        badge.owner = new Owner();
        emf.runInTransaction(em -> em.persist(badge));
        assertEquals(new BadgeKey(badge.owner.id, "new"), badge.id);
        assertBadge(badge.id);
    }

    @Test
    public void testTwoDerivedComponentsWithoutId() {
        long first = owner();
        long second = owner();
        emf.runInTransaction(em -> {
            Pair pair = new Pair();
            pair.first = em.find(Owner.class, first);
            pair.second = em.find(Owner.class, second);
            em.persist(pair);
        });
        emf.getCache().evictAll();
        emf.runInTransaction(em -> {
            Pair pair = em.find(Pair.class, new PairKey(first, second));
            assertEquals(first, pair.first.id);
            assertEquals(second, pair.second.id);
        });
    }

    @Test
    public void testParentWithDerivedRecordId() {
        long owner = owner();
        emf.runInTransaction(em -> {
            Badge badge = new Badge();
            badge.id = new BadgeKey(0, "parent");
            badge.owner = em.find(Owner.class, owner);
            em.persist(badge);
            Stamp stamp = new Stamp();
            stamp.id = new StampKey(null, 3);
            stamp.badge = badge;
            em.persist(stamp);
            assertEquals(new StampKey(new BadgeKey(owner, "parent"), 3), stamp.id);
        });
        emf.getCache().evictAll();
        emf.runInTransaction(em -> {
            Stamp stamp = em.createQuery("select s from RecStamp s", Stamp.class).getSingleResult();
            assertEquals(new StampKey(new BadgeKey(owner, "parent"), 3), stamp.id);
            assertEquals(owner, stamp.badge.owner.id);
        });
    }

    private long owner() {
        Owner owner = new Owner();
        emf.runInTransaction(em -> em.persist(owner));
        return owner.id;
    }

    private void assertBadge(BadgeKey key) {
        emf.getCache().evictAll();
        emf.runInTransaction(em -> {
            Badge badge = em.find(Badge.class, key);
            assertNotNull(badge);
            assertEquals(key, badge.id);
            assertEquals(key.owner(), badge.owner.id);
        });
    }
}
