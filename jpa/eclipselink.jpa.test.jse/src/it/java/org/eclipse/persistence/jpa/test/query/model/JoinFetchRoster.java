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

// Contributors:
//     12/24/2026: Doug Clarke
//       - #3162: Paginate an ordered collection whose elements fetch join their own collections (developed with AI assistance)
package org.eclipse.persistence.jpa.test.query.model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.JoinFetch;
import org.eclipse.persistence.annotations.JoinFetchType;

/**
 * A roster with an ordered collection of members, and one sorted by an attribute. Each member fetch joins its own
 * collections, so that its rows repeat in the batch read of the roster's collection.
 */
@Entity
@Table(name = "JF_ROSTER")
public class JoinFetchRoster {

    @Id
    private long id;

    @OneToMany(cascade = CascadeType.ALL)
    @JoinColumn(name = "ROSTER_ID")
    @OrderColumn(name = "MEMBER_POS")
    @JoinFetch(JoinFetchType.OUTER)
    private List<Member> members = new ArrayList<>();

    @OneToMany(cascade = CascadeType.ALL)
    @JoinColumn(name = "SORTED_ROSTER_ID")
    @OrderBy("name DESC")
    @JoinFetch(JoinFetchType.OUTER)
    private List<Member> sorted = new ArrayList<>();

    public JoinFetchRoster() {
    }

    public JoinFetchRoster(long id) {
        this.id = id;
    }

    public long getId() {
        return id;
    }

    public List<Member> getMembers() {
        return members;
    }

    public List<Member> getSorted() {
        return sorted;
    }

    @Entity
    @Table(name = "JF_ROSTER_MEMBER")
    public static class Member {

        @Id
        private long id;

        private String name;

        @ElementCollection
        @CollectionTable(name = "JF_ROSTER_ALIAS", joinColumns = @JoinColumn(name = "MEMBER_ID"))
        @Column(name = "ALIAS_TEXT")
        @JoinFetch(JoinFetchType.OUTER)
        private Set<String> aliases = new HashSet<>();

        @OneToMany(cascade = CascadeType.ALL)
        @JoinColumn(name = "MEMBER_ID")
        @OrderColumn(name = "BADGE_POS")
        @JoinFetch(JoinFetchType.OUTER)
        private List<Badge> badges = new ArrayList<>();

        public Member() {
        }

        public Member(long id, String name) {
            this.id = id;
            this.name = name;
        }

        public long getId() {
            return id;
        }

        public String getName() {
            return name;
        }

        public Set<String> getAliases() {
            return aliases;
        }

        public List<Badge> getBadges() {
            return badges;
        }
    }

    @Entity
    @Table(name = "JF_ROSTER_BADGE")
    public static class Badge {

        @Id
        private long id;

        public Badge() {
        }

        public Badge(long id) {
            this.id = id;
        }

        public long getId() {
            return id;
        }
    }
}
