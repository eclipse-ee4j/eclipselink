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

package org.eclipse.persistence.jpa.test.cache;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Function;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Navigated id predicates whose Java equality is not database equality. Robert's
 * PR-3561-cache-checks {@code TestBulkKeySemantics}.
 */
@RunWith(EmfRunner.class)
public class TestBulkKeySemantics {

    @Entity(name = "BulkKeyRow")
    @Table(name = "BULK_KEY_ROW")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Row {
        @Id
        public long id;
        public String label;
        @ManyToOne
        public Team team;
        @ManyToOne
        public Price price;
    }

    @Entity(name = "BulkKeyTeam")
    @Table(name = "BULK_KEY_TEAM")
    @Cache(isolation = CacheIsolationType.ISOLATED)
    public static class Team {
        @Id
        public long id;
        public String title;
    }

    @Entity(name = "BulkKeyPrice")
    @Table(name = "BULK_KEY_PRICE")
    @Cache(isolation = CacheIsolationType.ISOLATED)
    public static class Price {
        @Id
        @Column(precision = 9, scale = 2)
        public BigDecimal id;
    }

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {Row.class, Team.class, Price.class})
    private EntityManagerFactory factory;

    private static final long FIRST = 9007199254740992L;

    @Before
    public void seed() {
        factory.runInTransaction(em -> {
            for (String name : List.of("BulkKeyRow", "BulkKeyTeam", "BulkKeyPrice")) {
                em.createQuery("DELETE FROM " + name).executeUpdate();
            }
            for (int i = 0; i < 2; i++) {
                Row row = new Row();
                row.id = i + 1;
                row.label = "before";
                row.team = new Team();
                row.team.id = FIRST + i;
                row.team.title = i == 0 ? "A" : "B";
                em.persist(row.team);
                row.price = new Price();
                row.price.id = new BigDecimal(i == 0 ? "1.20" : "1.10");
                em.persist(row.price);
                em.persist(row);
            }
        });
        factory.getCache().evictAll();
        Assert.assertEquals("before", read(1L));
        Assert.assertEquals("before", read(2L));
    }

    private String read(long id) {
        try (EntityManager em = factory.createEntityManager()) {
            Row row = em.find(Row.class, id);
            return row == null ? null : row.label;
        }
    }

    private void verify(String expected) {
        String cached = read(1L);
        String sibling = read(2L);
        factory.getCache().evictAll();
        Assert.assertEquals("database row", expected, read(1L));
        Assert.assertEquals("database sibling", "before", read(2L));
        Assert.assertEquals("cached sibling", "before", sibling);
        Assert.assertEquals("fresh EM before eviction", expected, cached);
    }

    private void change(String predicate, Function<EntityManager, Object> parameter, boolean remove) {
        factory.runInTransaction(em -> {
            String operation = remove
                    ? "DELETE FROM BulkKeyRow r"
                    : "UPDATE BulkKeyRow r SET r.label = 'after'";
            Assert.assertEquals("affected rows", 1, em.createQuery(operation + " WHERE " + predicate)
                    .setParameter("v", parameter.apply(em))
                    .executeUpdate());
        });
        verify(remove ? null : "after");
    }

    @Test
    public void byTitle() {
        change("r.team.title = :v", em -> "A", false);
    }

    @Test
    public void longRange() {
        change("r.team.id < :v", em -> FIRST + 1, false);
    }

    @Test
    public void longRangeDelete() {
        change("r.team.id < :v", em -> FIRST + 1, true);
    }

    @Test
    public void longEq() {
        change("r.team.id = :v", em -> FIRST, false);
    }

    @Test
    public void decimalIn() {
        change("r.price.id IN :v", em -> List.of(new BigDecimal("1.2")), false);
    }

    @Test
    public void decimalInDelete() {
        change("r.price.id IN :v", em -> List.of(new BigDecimal("1.2")), true);
    }

    @Test
    public void decimalEq() {
        change("r.price.id = :v", em -> new BigDecimal("1.2"), false);
    }

    @Test
    public void decimalInExact() {
        change("r.price.id IN :v", em -> List.of(new BigDecimal("1.20")), false);
    }

    @Test
    public void teamIn() {
        change("r.team IN :v", em -> List.of(em.find(Team.class, FIRST)), false);
    }
}
