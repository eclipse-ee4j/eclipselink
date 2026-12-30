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
import java.util.List;
import java.util.Map;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/** A record constructor must see all of the supplied relationships, including on the first merge pass. */
@RunWith(EmfRunner.class)
public class TestMergeRecordConstructors {
    @Entity(name = "MergeMember")
    @Table(name = "MRC_MEMBER")
    public static class Member {
        @Id
        long id;
        public Member() {}
        Member(long id) { this.id = id; }
    }

    @Embeddable
    public static class Settings {
        @ManyToOne
        @JoinColumn(name = "LEAD_ID")
        Member lead;

        Member getLead() {
            return lead;
        }
    }

    @Embeddable
    public record Team(@Column(name = "TEAM_STATE") String state,
            @ManyToMany(fetch = FetchType.EAGER)
            @JoinTable(name = "MRC_MEMBERS", joinColumns = @JoinColumn(name = "OWNER_ID"),
                    inverseJoinColumns = @JoinColumn(name = "MEMBER_ID")) List<Member> members,
            @ManyToMany(fetch = FetchType.EAGER)
            @JoinTable(name = "MRC_PAIRS", joinColumns = @JoinColumn(name = "OWNER_ID"),
                    inverseJoinColumns = @JoinColumn(name = "VALUE_ID"))
            @MapKeyJoinColumn(name = "KEY_ID") Map<Member, Member> pairs,
            @Embedded Settings settings) {
        public Team {
            if ("staffed".equals(state) && members.isEmpty()) {
                throw new IllegalArgumentException("A staffed team needs a member");
            }
            if ("paired".equals(state) && pairs.isEmpty()) {
                throw new IllegalArgumentException("A paired team needs a pair");
            }
            if ("assigned".equals(state)) {
                Objects.requireNonNull(settings.getLead(), "An assigned team needs a lead");
            }
        }
    }

    @Entity(name = "MergeTeamOwner")
    @Table(name = "MRC_OWNER")
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Owner {
        @Id
        long id;
        @Embedded
        Team team;

        void setTeam(Team team) {
            this.team = team;
        }

        Team getTeam() {
            return team;
        }
    }

    @Emf(name = "mergeTeam", createTables = DDLGen.DROP_CREATE, classes = {Owner.class, Member.class, Settings.class, Team.class})
    private EntityManagerFactory emf;

    private Owner detached(long id) {
        Owner owner = new Owner();
        owner.id = id;
        owner.setTeam(new Team("open", new ArrayList<>(), new HashMap<>(), new Settings()));
        emf.runInTransaction(em -> em.persist(owner));
        emf.getCache().evictAll();
        return emf.callInTransaction(em -> em.find(Owner.class, id));
    }

    @Test
    public void testNewListElement() {
        Owner owner = detached(10);
        Member newMember = new Member(11);
        owner.setTeam(new Team("staffed", new ArrayList<>(List.of(newMember)), new HashMap<>(), new Settings()));
        emf.runInTransaction(em -> {
            em.merge(owner);
            em.persist(newMember);
        });
        emf.getCache().evictAll();
        assertEquals(Long.valueOf(11), emf.callInTransaction(em -> em.find(Owner.class, 10L).getTeam().members().get(0).id));
    }

    @Test
    public void testNewMapKey() {
        Owner owner = detached(20);
        Member key = new Member(21);
        Member existing = new Member(22);
        emf.runInTransaction(em -> em.persist(existing));
        owner.setTeam(new Team("paired", new ArrayList<>(), new HashMap<>(Map.of(key, existing)), new Settings()));
        emf.runInTransaction(em -> {
            em.merge(owner);
            em.persist(key);
        });
        emf.getCache().evictAll();
        long stored = emf.callInTransaction(em -> em.createNativeQuery(
                "SELECT KEY_ID FROM MRC_PAIRS WHERE OWNER_ID = 20", Long.class).getSingleResult());
        assertEquals(21L, stored);
    }

    @Test
    public void testNewMapValue() {
        Owner owner = detached(40);
        Member key = new Member(41);
        Member value = new Member(42);
        emf.runInTransaction(em -> em.persist(key));
        owner.setTeam(new Team("paired", new ArrayList<>(), new HashMap<>(Map.of(key, value)), new Settings()));
        emf.runInTransaction(em -> {
            em.merge(owner);
            em.persist(value);
        });
        emf.getCache().evictAll();
        long stored = emf.callInTransaction(em -> em.createNativeQuery(
                "SELECT VALUE_ID FROM MRC_PAIRS WHERE OWNER_ID = 40", Long.class).getSingleResult());
        assertEquals(42L, stored);
    }

    @Test
    public void testNewNestedReference() {
        Owner owner = detached(30);
        Member lead = new Member(31);
        Settings settings = new Settings();
        settings.lead = lead;
        owner.setTeam(new Team("assigned", new ArrayList<>(), new HashMap<>(), settings));
        emf.runInTransaction(em -> {
            em.merge(owner);
            em.persist(lead);
        });
        emf.getCache().evictAll();
        assertEquals(Long.valueOf(31), emf.callInTransaction(em -> em.find(Owner.class, 30L).getTeam().settings().getLead().id));
    }
}
