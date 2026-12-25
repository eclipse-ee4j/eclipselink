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
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Objects;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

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
        /** An id with only one of the components must never be created. */
        public PairKey {
            Objects.requireNonNull(first, "first");
            Objects.requireNonNull(second, "second");
            if (first <= 0 || second <= 0) {
                throw new IllegalArgumentException(first + ", " + second);
            }
        }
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

    /** The relationship itself is the id, there is no other attribute for it. */
    @Entity(name = "RecProfile")
    @Table(name = "REC_MI_PROFILE")
    public static class Profile {
        @Id
        @OneToOne
        @JoinColumn(name = "OWNER_ID")
        private Owner owner;
    }

    @Entity(name = "RecProfileBadge")
    @Table(name = "REC_MI_PROFILE_BADGE")
    public static class ProfileBadge {
        @EmbeddedId
        private BadgeKey id;
        @MapsId("owner")
        @ManyToOne
        @JoinColumn(name = "OWNER_ID")
        private Profile profile;
    }

    /** The database generates the id when the owner is inserted, so persist doesn't know it yet. */
    @Entity(name = "RecIdentityOwner")
    @Table(name = "REC_MI_IDENTITY_OWNER")
    public static class IdentityOwner {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private long id;
        private String name;
    }

    @Entity(name = "RecIdentityBadge")
    @Table(name = "REC_MI_IDENTITY_BADGE")
    public static class IdentityBadge {
        @EmbeddedId
        private BadgeKey id;
        @MapsId("owner")
        @ManyToOne(cascade = CascadeType.PERSIST)
        @JoinColumn(name = "OWNER_ID")
        private IdentityOwner owner;
        private String note;

        /** Only a write inside of the entity is tracked. */
        void setNote(String note) {
            this.note = note;
        }
    }

    /** Without a generated value the id is null, the one of {@link IdentityOwner} is 0. */
    @Entity(name = "RecIdentityWrapperOwner")
    @Table(name = "REC_MI_IDENTITY_WRAPPER_OWNER")
    public static class IdentityWrapperOwner {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;
        private String name;
    }

    /** Every component of the id is generated by the database, and the id rejects missing ones. */
    @Entity(name = "RecIdentityPair")
    @Table(name = "REC_MI_IDENTITY_PAIR")
    public static class IdentityPair {
        @EmbeddedId
        private PairKey id;
        @MapsId("first")
        @ManyToOne(cascade = CascadeType.PERSIST)
        @JoinColumn(name = "FIRST_ID")
        private IdentityOwner first;
        @MapsId("second")
        @ManyToOne(cascade = CascadeType.PERSIST)
        @JoinColumn(name = "SECOND_ID")
        private IdentityWrapperOwner second;
    }

    @Embeddable
    public record NoteKey(PairKey pair, @Column(name = "NOTE_NO") int noteNo) {
        public NoteKey {
            Objects.requireNonNull(pair, "pair");
        }
    }

    /** The id of the parent isn't complete before its own parents are inserted. */
    @Entity(name = "RecIdentityNote")
    @Table(name = "REC_MI_IDENTITY_NOTE")
    public static class IdentityNote {
        @EmbeddedId
        private NoteKey id;
        @MapsId("pair")
        @ManyToOne(cascade = CascadeType.PERSIST)
        @JoinColumn(name = "FIRST_ID", referencedColumnName = "FIRST_ID")
        @JoinColumn(name = "SECOND_ID", referencedColumnName = "SECOND_ID")
        private IdentityPair pair;
    }

    @Embeddable
    public static class ClassKey {
        @Column(name = "OWNER_ID")
        private long owner;
        private String kind;

        public ClassKey() {
        }

        ClassKey(long owner, String kind) {
            this.owner = owner;
            this.kind = kind;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof ClassKey key && owner == key.owner && Objects.equals(kind, key.kind);
        }

        @Override
        public int hashCode() {
            return Objects.hash(owner, kind);
        }
    }

    @Entity(name = "RecIdentityClassBadge")
    @Table(name = "REC_MI_IDENTITY_CLASS_BADGE")
    public static class IdentityClassBadge {
        @EmbeddedId
        private ClassKey id;
        @MapsId("owner")
        @ManyToOne(cascade = CascadeType.PERSIST)
        @JoinColumn(name = "OWNER_ID")
        private IdentityOwner owner;
    }

    /** The whole id is derived, it isn't embedded. */
    @Entity(name = "RecIdentityDetail")
    @Table(name = "REC_MI_IDENTITY_DETAIL")
    public static class IdentityDetail {
        @Id
        private long id;
        @MapsId
        @OneToOne(cascade = CascadeType.PERSIST)
        @JoinColumn(name = "OWNER_ID")
        private IdentityOwner owner;
    }

    @Embeddable
    record HiddenKey(@Column(name = "OWNER_ID") long owner, String kind) {
    }

    @Entity(name = "RecHiddenBadge")
    @Table(name = "REC_MI_HIDDEN_BADGE")
    public static class HiddenBadge {
        @EmbeddedId
        private HiddenKey id;
        @MapsId("owner")
        @ManyToOne
        @JoinColumn(name = "OWNER_ID")
        private Owner owner;
        private String note;

        /** Only a write inside of the entity is tracked. */
        void setNote(String note) {
            this.note = note;
        }
    }

    @Emf(name = "recordMapsId", createTables = DDLGen.DROP_CREATE, classes = {Owner.class, Badge.class, BadgeKey.class,
            Pair.class, PairKey.class, Stamp.class, StampKey.class, Profile.class, ProfileBadge.class,
            IdentityOwner.class, IdentityBadge.class, IdentityClassBadge.class, ClassKey.class, IdentityDetail.class,
            IdentityWrapperOwner.class, IdentityPair.class, IdentityNote.class, NoteKey.class,
            HiddenBadge.class, HiddenKey.class})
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
        savePair(owner(), owner(), null);
    }

    @Test
    public void testTwoDerivedComponentsWithCompleteId() {
        long first = owner();
        long second = owner();
        savePair(first, second, new PairKey(first, second));
    }

    private void savePair(long first, long second, PairKey key) {
        emf.runInTransaction(em -> {
            Pair pair = new Pair();
            pair.id = key;
            pair.first = em.find(Owner.class, first);
            pair.second = em.find(Owner.class, second);
            em.persist(pair);
            em.flush();
            assertEquals(new PairKey(first, second), pair.id);
            if (key != null) {
                assertSame(key, pair.id);
            }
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

    /** The id of the parent is a relationship, which provides the derived component. */
    @Test
    public void testParentWithRelationshipAsId() {
        long owner = owner();
        emf.runInTransaction(em -> {
            Profile profile = new Profile();
            profile.owner = em.find(Owner.class, owner);
            em.persist(profile);
        });
        BadgeKey complete = new BadgeKey(owner, "complete");
        emf.runInTransaction(em -> {
            for (BadgeKey key : new BadgeKey[] {complete, new BadgeKey(0, "derived")}) {
                ProfileBadge badge = new ProfileBadge();
                badge.id = key;
                badge.profile = em.find(Profile.class, owner);
                em.persist(badge);
                em.flush();
                assertEquals(new BadgeKey(owner, key.kind()), badge.id);
                if (key == complete) {
                    assertSame(complete, badge.id);
                }
            }
        });
        emf.getCache().evictAll();
        emf.runInTransaction(em -> {
            for (String kind : new String[] {"complete", "derived"}) {
                assertEquals(owner, em.find(ProfileBadge.class, new BadgeKey(owner, kind)).profile.owner.id);
            }
        });
    }

    @Test
    public void testIdentityOfNewParent() {
        IdentityBadge badge = new IdentityBadge();
        badge.id = new BadgeKey(0, "identity");
        badge.owner = new IdentityOwner();
        IdentityClassBadge classBadge = new IdentityClassBadge();
        classBadge.id = new ClassKey(0, "identity");
        classBadge.owner = new IdentityOwner();
        IdentityDetail detail = new IdentityDetail();
        detail.owner = new IdentityOwner();
        emf.runInTransaction(em -> {
            em.persist(badge);
            em.persist(classBadge);
            em.persist(detail);
            em.flush();
            assertTrue(badge.owner.id > 0);
            assertEquals(new BadgeKey(badge.owner.id, "identity"), badge.id);
            assertEquals(new ClassKey(classBadge.owner.id, "identity"), classBadge.id);
            assertEquals(detail.owner.id, detail.id);
            // Neither the new id nor this may look like a change of the id.
            em.flush();
            badge.setNote("changed");
        });
        for (boolean cached : new boolean[] {true, false}) {
            if (!cached) {
                emf.getCache().evictAll();
            }
            for (boolean transaction : new boolean[] {true, false}) {
                try (EntityManager em = emf.createEntityManager()) {
                    if (transaction) {
                        em.getTransaction().begin();
                    }
                    IdentityBadge found = em.find(IdentityBadge.class, badge.id);
                    assertEquals(badge.id, found.id);
                    assertEquals("changed", found.note);
                    assertEquals(classBadge.id, em.find(IdentityClassBadge.class, classBadge.id).id);
                    assertEquals(detail.owner.id, em.find(IdentityDetail.class, detail.owner.id).id);
                    if (transaction) {
                        em.getTransaction().commit();
                    }
                }
            }
        }
    }

    /** Without an explicit flush the id is known after the commit. */
    @Test
    public void testIdentityOfNewParentAfterCommit() {
        IdentityClassBadge badge = new IdentityClassBadge();
        badge.id = new ClassKey(0, "commit");
        badge.owner = new IdentityOwner();
        IdentityBadge other = new IdentityBadge();
        other.owner = new IdentityOwner();
        other.id = new BadgeKey(0, "commit");
        emf.runInTransaction(em -> {
            em.persist(other);
            em.persist(badge);
        });
        assertEquals(badge.owner.id, badge.id.owner);
        assertEquals(other.owner.id, other.id.owner());
    }

    /** The constructor of the id must not be called before the ids of both parents are known. */
    @Test
    public void testIdentityOfTwoParents() {
        for (boolean flush : new boolean[] {true, false}) {
            for (int existing = 0; existing < 4; existing++) {
                IdentityPair pair = pair(existing);
                emf.runInTransaction(em -> {
                    findParents(em, pair);
                    em.persist(pair);
                    if (flush) {
                        em.flush();
                        assertEquals(new PairKey(pair.first.id, pair.second.id), pair.id);
                        // The new id may not look like a change of the id.
                        em.flush();
                    }
                });
                assertPair(pair);
            }
        }
    }

    @Test
    public void testParentWithIdentityOfTwoParents() {
        for (boolean flush : new boolean[] {true, false}) {
            for (int existing = 0; existing < 4; existing++) {
                IdentityNote note = new IdentityNote();
                note.pair = pair(existing);
                emf.runInTransaction(em -> {
                    findParents(em, note.pair);
                    em.persist(note);
                    if (flush) {
                        em.flush();
                        assertEquals(new NoteKey(new PairKey(note.pair.first.id, note.pair.second.id), 0), note.id);
                        em.flush();
                    }
                });
                assertPair(note.pair);
                assertEquals(new NoteKey(note.pair.id, 0), note.id);
                emf.getCache().evictAll();
                emf.runInTransaction(em -> assertEquals(note.pair.id, em.find(IdentityNote.class, note.id).pair.id));
            }
        }
    }

    private static void findParents(EntityManager em, IdentityPair pair) {
        pair.first = pair.first.id == 0 ? pair.first : em.find(IdentityOwner.class, pair.first.id);
        pair.second = pair.second.id == null ? pair.second : em.find(IdentityWrapperOwner.class, pair.second.id);
    }

    /** Create a pair whose first (1) and second (2) parent is in the database already. */
    private IdentityPair pair(int existing) {
        IdentityPair pair = new IdentityPair();
        pair.first = new IdentityOwner();
        pair.second = new IdentityWrapperOwner();
        emf.runInTransaction(em -> {
            if ((existing & 1) != 0) {
                em.persist(pair.first);
            }
            if ((existing & 2) != 0) {
                em.persist(pair.second);
            }
        });
        return pair;
    }

    private void assertPair(IdentityPair pair) {
        PairKey key = new PairKey(pair.first.id, pair.second.id);
        assertTrue(key.first() > 0 && key.second() > 0);
        assertEquals(key, pair.id);
        for (boolean cached : new boolean[] {true, false}) {
            if (!cached) {
                emf.getCache().evictAll();
            }
            emf.runInTransaction(em -> {
                IdentityPair found = em.find(IdentityPair.class, key);
                assertEquals(key, found.id);
                assertEquals(key.first().longValue(), found.first.id);
                assertEquals(key.second(), found.second.id);
            });
        }
    }

    @Test
    public void testRecordThatIsNotPublic() {
        long owner = owner();
        HiddenKey key = new HiddenKey(owner, "hidden");
        emf.runInTransaction(em -> {
            HiddenBadge badge = new HiddenBadge();
            badge.id = new HiddenKey(0, "hidden");
            badge.owner = em.find(Owner.class, owner);
            em.persist(badge);
            em.flush();
            assertEquals(key, badge.id);
        });
        emf.runInTransaction(em -> em.find(HiddenBadge.class, key).setNote("changed"));
        emf.getCache().evictAll();
        emf.runInTransaction(em -> {
            HiddenBadge badge = em.find(HiddenBadge.class, key);
            assertEquals(key, badge.id);
            assertEquals("changed", badge.note);
            em.refresh(badge);
            assertEquals(key, badge.id);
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
