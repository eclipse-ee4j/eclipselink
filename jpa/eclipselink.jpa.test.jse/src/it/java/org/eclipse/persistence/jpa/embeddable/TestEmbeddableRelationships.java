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
package org.eclipse.persistence.jpa.embeddable;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import org.eclipse.persistence.indirection.IndirectContainer;
import org.eclipse.persistence.internal.indirection.DatabaseValueHolder;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

@RunWith(EmfRunner.class)
public class TestEmbeddableRelationships {

    @Entity(name = "BadgeHolder")
    @Table(name = "PROJ_BADGE_HOLDER")
    public static class BadgeHolder {
        @Id
        int id;
        @Embedded
        HolderInfo info;
    }

    @Embeddable
    public static class HolderInfo {
        String displayName;
        @OneToOne(mappedBy = "holder")
        Badge badge;
    }

    @Entity(name = "ProjectionHolderBadge")
    @Table(name = "PROJ_BADGE")
    public static class Badge {
        @Id
        int id;
        @OneToOne
        @JoinColumn(name = "HOLDER_ID")
        BadgeHolder holder;
    }

    @Entity(name = "TagOwner")
    @Table(name = "PROJ_TAG_OWNER")
    public static class TagOwner {
        @Id
        int id;
        @ManyToOne
        @JoinColumn(name = "FRIEND_ID")
        TagOwner friend;
        @ElementCollection
        @CollectionTable(name = "PROJ_FRIEND_TAG", joinColumns = @JoinColumn(name = "OWNER_ID"))
        @Column(name = "TAG_NAME")
        Set<String> tags = new HashSet<>();
    }

    @Entity(name = "ProjectionListing")
    @Table(name = "PROJ_LISTING")
    public static class Listing {
        @Id
        int id;
        @Embedded
        ListingInfo info;
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "PROJ_LISTING_ROLE", joinColumns = @JoinColumn(name = "LISTING_ID"))
        List<ListingRole> roles;
    }

    @Embeddable
    public record ListingRole(String roleName, @ManyToOne TagOwner owner) {
    }

    @Embeddable
    public record ListingInfo(@Embedded ListingDetails details, @ManyToOne TagOwner owner,
            @ManyToMany(fetch = FetchType.EAGER)
            @JoinTable(name = "PROJ_LISTING_MEMBER", joinColumns = @JoinColumn(name = "LISTING_ID"),
                    inverseJoinColumns = @JoinColumn(name = "OWNER_ID"))
            List<TagOwner> members,
            @ElementCollection(fetch = FetchType.EAGER)
            @CollectionTable(name = "PROJ_LISTING_ENTRY", joinColumns = @JoinColumn(name = "LISTING_ID"))
            List<ListingEntry> entries,
            @ElementCollection(fetch = FetchType.LAZY)
            @CollectionTable(name = "PROJ_PENDING_ROLE", joinColumns = @JoinColumn(name = "LISTING_ID"))
            List<ListingRole> pendingRoles) {
    }

    @Embeddable
    public static class ListingEntry {
        @ManyToOne
        @JoinColumn(name = "OWNER_ID")
        TagOwner owner;
    }

    @Embeddable
    public static class ListingDetails {
        String description;
        @ElementCollection
        @CollectionTable(name = "PROJ_LISTING_TAG", joinColumns = @JoinColumn(name = "LISTING_ID"))
        @Column(name = "TAG_NAME")
        Set<String> tags = new HashSet<>();
        @ElementCollection(fetch = FetchType.LAZY)
        @CollectionTable(name = "PROJ_PENDING_ENTRY", joinColumns = @JoinColumn(name = "LISTING_ID"))
        List<ListingEntry> pendingEntries = List.of();
    }

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {BadgeHolder.class, HolderInfo.class, Badge.class, TagOwner.class,
            Listing.class, ListingInfo.class, ListingDetails.class, ListingEntry.class, ListingRole.class})
    private EntityManagerFactory emf;
    private EntityManager em;

    @Before
    public void begin() {
        em = emf.createEntityManager();
        em.getTransaction().begin();
    }

    @After
    public void rollback() {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        em.close();
    }

    private BadgeHolder persistHolder(int id, String name) {
        BadgeHolder holder = new BadgeHolder();
        holder.id = id;
        holder.info = new HolderInfo();
        holder.info.displayName = name;
        em.persist(holder);
        return holder;
    }

    @Test
    public void testProjectedInverseOneToOne() {
        Badge badge = new Badge();
        badge.id = 17;
        badge.holder = persistHolder(1, "Ada");
        badge.holder.info.badge = badge;
        em.persist(badge);
        persistHolder(2, "Ben");
        em.flush();
        em.clear();

        List<HolderInfo> results = em.createQuery("SELECT h.info FROM BadgeHolder h ORDER BY h.info.displayName",
                HolderInfo.class).getResultList();
        assertEquals(2, results.size());
        assertEquals("Ada", results.get(0).displayName);
        assertNotNull(results.get(0).badge);
        assertEquals(17, results.get(0).badge.id);
        assertEquals("Ben", results.get(1).displayName);
        assertNull(results.get(1).badge);
    }

    private TagOwner persistOwner(int id, TagOwner friend, String... tags) {
        TagOwner owner = new TagOwner();
        owner.id = id;
        owner.friend = friend;
        owner.tags.addAll(List.of(tags));
        em.persist(owner);
        return owner;
    }

    @Test
    public void testEntityAgentFindDetachesRecordComponents() {
        assertDetachedComponents(agent -> assertRecordElement(agent.find(Listing.class, 1)));
    }

    @Test
    public void testEntityAgentQueryDetachesRecordComponents() {
        assertDetachedComponents(agent -> assertRecordElement(agent.createQuery("SELECT l FROM ProjectionListing l",
                Listing.class).getSingleResult()));
    }

    private static ListingInfo assertRecordElement(Listing listing) {
        assertEquals(1, listing.roles.size());
        ListingRole role = listing.roles.get(0);
        assertEquals("Editor", role.roleName());
        assertSame(listing.info.owner(), role.owner());
        return listing.info;
    }

    @Test
    public void testEntityAgentDetachesProjectedRecordComponents() {
        assertDetachedComponents(agent -> {
            Object[] row = agent.createQuery("SELECT l.info, l.info.owner FROM ProjectionListing l",
                    Object[].class).getSingleResult();
            ListingInfo info = (ListingInfo) row[0];
            assertSame(info.owner(), row[1]);
            return info;
        });
    }

    private void assertDetachedComponents(Function<EntityAgent, ListingInfo> read) {
        ListingDetails details = new ListingDetails();
        details.description = "Home";
        details.tags.add("blue");
        Listing listing = new Listing();
        listing.id = 1;
        TagOwner owner = persistOwner(2, null, "green", "red");
        persistOwner(3, null, "orange");
        persistOwner(4, null, "purple");
        listing.info = new ListingInfo(details, owner, List.of(owner), List.of(), List.of());
        listing.roles = List.of(new ListingRole("Editor", owner));
        em.persist(listing);
        em.flush();
        // Seed the collection row independently of the record's aggregate collection write path.
        em.createNativeStatement("INSERT INTO PROJ_LISTING_ENTRY (LISTING_ID, OWNER_ID) VALUES (1, 2)").execute();
        em.createNativeStatement("INSERT INTO PROJ_PENDING_ENTRY (LISTING_ID, OWNER_ID) VALUES (1, 3)").execute();
        em.createNativeStatement("INSERT INTO PROJ_PENDING_ROLE (LISTING_ID, OWNER_ID, ROLENAME) "
                + "VALUES (1, 4, 'Reader')").execute();
        em.getTransaction().commit();
        try {
            ListingInfo info;
            try (var agent = emf.createEntityAgent()) {
                info = read.apply(agent);
            }
            assertEquals("Home", info.details().description);
            assertEquals(2, info.owner().id);
            assertEquals(1, info.members().size());
            assertSame(info.owner(), info.members().get(0));
            assertEquals(1, info.entries().size());
            assertSame(info.owner(), info.entries().get(0).owner);
            assertDetached(info.details().tags);
            assertDetached(info.owner().tags);
            try (var other = emf.createEntityAgent()) {
                assertEquals(Set.of("blue"), other.fetch(info.details().tags));
                assertEquals(Set.of("green", "red"), other.fetch(info.owner().tags));
            }
            assertDeferredElements(info);
        } finally {
            emf.runInTransaction(cleanup -> {
                for (String table : List.of("PROJ_PENDING_ROLE", "PROJ_PENDING_ENTRY", "PROJ_LISTING_ROLE",
                        "PROJ_LISTING_ENTRY", "PROJ_LISTING_MEMBER", "PROJ_LISTING_TAG", "PROJ_LISTING",
                        "PROJ_FRIEND_TAG", "PROJ_TAG_OWNER")) {
                    cleanup.createNativeStatement("DELETE FROM " + table).execute();
                }
            });
        }
    }

    private void assertDeferredElements(ListingInfo info) {
        assertDetached(info.details().pendingEntries);
        assertDetached(info.pendingRoles());
        TagOwner entryOwner;
        TagOwner roleOwner;
        try (var agent = emf.createEntityAgent()) {
            var entries = agent.fetch(info.details().pendingEntries);
            var roles = agent.fetch(info.pendingRoles());
            assertEquals(1, entries.size());
            assertEquals(1, roles.size());
            assertEquals("Reader", roles.get(0).roleName());
            entryOwner = entries.get(0).owner;
            roleOwner = roles.get(0).owner();
            assertNotNull(entryOwner);
            assertNotNull(roleOwner);
            assertEquals(3, entryOwner.id);
            assertEquals(4, roleOwner.id);
        }
        assertDetached(entryOwner.tags);
        assertDetached(roleOwner.tags);
        try (var other = emf.createEntityAgent()) {
            assertEquals(Set.of("orange"), other.fetch(entryOwner.tags));
            assertEquals(Set.of("purple"), other.fetch(roleOwner.tags));
        }
    }

    private static void assertDetached(Collection<?> collection) {
        var holder = ((IndirectContainer<?>) collection).getValueHolder();
        assertFalse(holder.isInstantiated());
        assertNull(((DatabaseValueHolder<?>) holder).getSession());
        assertThrows(IllegalStateException.class, collection::size);
    }

    private void populateFriends() {
        TagOwner untagged = persistOwner(4, null);
        TagOwner tagged = persistOwner(3, untagged, "red", "blue");
        persistOwner(1, tagged);
        persistOwner(2, tagged);
        persistOwner(5, null, "green");
        em.flush();
        em.clear();
    }

    private List<Integer> ids(String jpql) {
        return em.createQuery(jpql, TagOwner.class).getResultList().stream()
                .map(owner -> owner.id).sorted().toList();
    }

    @Test
    public void testImplicitFriendCollectionPredicates() {
        populateFriends();
        assertEquals(List.of(3, 5), ids("FROM TagOwner WHERE tags IS NOT EMPTY"));
        assertEquals(List.of(1, 2), ids("FROM TagOwner WHERE friend.tags IS NOT EMPTY"));
        assertEquals(List.of(3), ids("FROM TagOwner WHERE friend.tags IS EMPTY"));
    }

    @Test
    public void testQualifiedFriendCollectionPredicates() {
        populateFriends();
        assertEquals(List.of(1, 2), ids("SELECT p FROM TagOwner p WHERE p.friend.tags IS NOT EMPTY"));
        assertEquals(List.of(3), ids("SELECT p FROM TagOwner p WHERE p.friend.tags IS EMPTY"));
    }

    @Test
    public void testJoinedFriendCollectionPredicates() {
        populateFriends();
        assertEquals(List.of(3), ids("SELECT p FROM TagOwner p JOIN p.friend f WHERE f.tags IS EMPTY"));
        assertEquals(List.of(1, 2, 4, 5), ids("SELECT p FROM TagOwner p LEFT JOIN p.friend f "
                + "WHERE f.tags IS NOT EMPTY OR f.id IS NULL"));
    }
}
