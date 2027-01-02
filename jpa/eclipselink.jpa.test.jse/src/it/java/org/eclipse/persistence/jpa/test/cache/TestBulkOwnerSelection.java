/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.persistence.*;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.annotations.ChangeTracking;
import org.eclipse.persistence.annotations.ChangeTrackingType;
import org.eclipse.persistence.config.CacheUsage;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.cache.model.IsolatedDepartment;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedRelatedItem;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.queries.InMemoryQueryIndirectionPolicy;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(EmfRunner.class)
public class TestBulkOwnerSelection {
    @Entity(name = "Review3561Shared")
    @Table(name = "B61_SH")
    @Cache(isolation = CacheIsolationType.SHARED)
    // This module static-weaves the entity. A field write in the test is compared
    // at commit only when change tracking stays deferred, which is how an unweaved
    // persistence unit runs this check.
    @ChangeTracking(ChangeTrackingType.DEFERRED)
    public static class Shared {
        @Id public long id;
        public String label;
        @ManyToOne public Bucket bucket;
    }

    @Entity(name = "Review3561Bucket")
    @Table(name = "B61_B")
    @Cache(isolation = CacheIsolationType.SHARED)
    public static class Bucket {
        @Id public long id;
    }

    @Entity(name = "Review3561Cost")
    @Table(name = "B61_COST")
    public static class Cost {
        @Id @Column(precision = 9, scale = 2) public BigDecimal id;
        public String label;
    }

    // Derby and MySQL generate a BLOB by default, which cannot be used as a primary key.
    public static class BinaryColumn implements org.eclipse.persistence.descriptors.DescriptorCustomizer {
        @Override public void customize(org.eclipse.persistence.descriptors.ClassDescriptor descriptor) {
            String driver = System.getProperty("jakarta.persistence.jdbc.driver", "");
            var field = descriptor.getMappingForAttributeName("id").getField();
            if (driver.contains("mysql")) field.setColumnDefinition("VARBINARY(8) NOT NULL");
            if (driver.contains("derby")) field.setColumnDefinition("VARCHAR(8) FOR BIT DATA NOT NULL");
        }
    }

    @org.eclipse.persistence.annotations.Customizer(BinaryColumn.class)
    @Entity(name = "Review3561Binary")
    @Table(name = "B61_BIN")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Binary {
        @Id @Column(length = 8) public byte[] id;
        public String label;
        @ManyToOne public IsolatedDepartment department;
    }

    public static class Key implements Serializable {
        public long tenant;
        public long id;
        public Key() {}
        Key(long id) { this.tenant = 7; this.id = id; }
        @Override public int hashCode() { return Objects.hash(tenant, id); }
        @Override public boolean equals(Object o) { return o instanceof Key k && k.id == id && k.tenant == tenant; }
    }

    @Entity(name = "Review3561Composite")
    @Table(name = "B61_COM")
    @IdClass(Key.class)
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Composite {
        @Id public long tenant;
        @Id public long id;
        public String label;
        @ManyToOne public IsolatedDepartment department;
    }

    @Entity(name = "Review3561Unit")
    @Table(name = "B61_U")
    @Inheritance(strategy = InheritanceType.SINGLE_TABLE)
    @Cache(isolation = CacheIsolationType.ISOLATED)
    public static class Unit {
        @Id public long id;
        public String name;
    }

    @Entity(name = "Review3561UnitChild")
    public static class UnitChild extends Unit {}

    @Embeddable
    public static class Details {
        @ManyToOne public IsolatedDepartment department;
        public String note;
    }

    @Entity(name = "Review3561Holder")
    @Table(name = "B61_H")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Holder {
        @Id public long id;
        @ManyToOne public Unit unit;
        @Embedded public Details details;
    }

    private static final List<String> RESET_TYPES = List.of(
            "ProtectedRelatedItem", "Review3561Composite", "Review3561Binary",
            "Review3561Shared", "Review3561Bucket", "Review3561Cost", "Review3561Holder",
            "Review3561Unit", "IsolatedDepartment");

    @Emf(name = "bulk-owner-selection", createTables = DDLGen.DROP_CREATE,
            classes = {ProtectedRelatedItem.class, IsolatedDepartment.class, Shared.class, Bucket.class,
                       Cost.class, Binary.class, Composite.class, Unit.class, UnitChild.class, Details.class, Holder.class})
    private EntityManagerFactory factory;

    @Before
    public void seed() {
        factory.runInTransaction(em -> {
            deleteRows(em);
            for (long id = 1; id <= 2; id++) {
                var d = new IsolatedDepartment();
                d.setId(10 + id);
                em.persist(d);
                var p = new ProtectedRelatedItem();
                p.setId(id);
                p.setDepartment(d);
                p.setLabel("before");
                em.persist(p);
                var b = new Bucket();
                b.id = 10 + id;
                em.persist(b);
                var s = new Shared();
                s.id = id;
                s.label = "before";
                s.bucket = b;
                em.persist(s);
                var cost = new Cost();
                cost.id = new BigDecimal(id == 1 ? "1.20" : "2.30");
                cost.label = "before";
                em.persist(cost);
                var bin = new Binary();
                bin.id = new byte[] {(byte)id};
                bin.label = "before";
                bin.department = d;
                em.persist(bin);
                var composite = new Composite();
                composite.id = id;
                composite.tenant = 7;
                composite.label = "before";
                composite.department = d;
                em.persist(composite);
                var unit = new UnitChild();
                unit.id = 10 + id;
                unit.name = "dept";
                em.persist(unit);
                var holder = new Holder();
                holder.id = id;
                holder.unit = unit;
                holder.details = new Details();
                holder.details.department = d;
                holder.details.note = "note";
                em.persist(holder);
            }
        });
        factory.getCache().evictAll();
    }

    // The JSE job shares one database. A later class deletes IsolatedDepartment.
    @After
    public void releaseSharedRows() {
        if (factory != null && factory.isOpen()) {
            factory.runInTransaction(TestBulkOwnerSelection::deleteRows);
        }
    }

    private static void deleteRows(EntityManager em) {
        for (String type : RESET_TYPES) {
            em.createQuery("DELETE FROM " + type).executeUpdate();
        }
    }

    private String read(Class<?> type, long id) {
        try (var em = factory.createEntityManager()) {
            Object key = id;
            if (type == Cost.class) key = new BigDecimal(id == 1 ? "1.20" : "2.30");
            if (type == Composite.class) key = new Key(id);
            if (type == Binary.class) key = new byte[] {(byte)id};
            Object row = em.find(type, key);
            if (row == null) return null;
            if (row instanceof ProtectedRelatedItem p) return p.getLabel();
            if (row instanceof Shared s) return s.label;
            if (row instanceof Cost c) return c.label;
            if (row instanceof Composite c) return c.label;
            if (row instanceof Binary b) return b.label;
            throw new AssertionError(type);
        }
    }

    private void warm(Class<?> type) {
        assertEquals("before", read(type, 1));
        assertEquals("before", read(type, 2));
    }

    private void check(Class<?> type, long id, String expected) {
        String cached = read(type, id);
        factory.getCache().evictAll();
        assertEquals("after eviction", expected, read(type, id));
        assertEquals("fresh EntityManager before eviction", expected, cached);
    }

    @Test
    public void reuseListWhenMovingOwner() {
        warm(ProtectedRelatedItem.class);
        factory.runInTransaction(em -> {
            var values = new ArrayList<>(List.of(em.find(IsolatedDepartment.class, 11L)));
            var other = em.find(IsolatedDepartment.class, 12L);
            assertEquals(1, em.createQuery("UPDATE ProtectedRelatedItem p SET p.department=:d, p.label='after' WHERE p.department IN :v")
                    .setParameter("v", values).setParameter("d", other).executeUpdate());
            values.set(0, other);
        });
        check(ProtectedRelatedItem.class, 1, "after");
    }

    @Test public void compositeUpdate() { composite(false); }
    @Test public void compositeDelete() { composite(true); }

    private void composite(boolean delete) {
        warm(Composite.class);
        factory.runInTransaction(em -> {
            var values = new ArrayList<>(List.of(em.find(IsolatedDepartment.class, 11L)));
            String op = delete ? "DELETE FROM Review3561Composite p" : "UPDATE Review3561Composite p SET p.label='after'";
            assertEquals(1, em.createQuery(op + " WHERE p.department IN :v").setParameter("v", values).executeUpdate());
            values.set(0, em.find(IsolatedDepartment.class, 12L));
        });
        check(Composite.class, 1, delete ? null : "after");
    }

    @Test public void sharedCompoundUpdate() { compound(false); }
    @Test public void sharedCompoundDelete() { compound(true); }

    private void compound(boolean delete) {
        warm(Shared.class);
        factory.runInTransaction(em -> {
            var values = new ArrayList<>(List.of(em.find(Bucket.class, 11L)));
            String op = delete ? "DELETE FROM Review3561Shared p" : "UPDATE Review3561Shared p SET p.label='after'";
            assertEquals(1, em.createQuery(op + " WHERE p.bucket IN :v AND p.label='before'")
                    .setParameter("v", values).executeUpdate());
            values.set(0, em.find(Bucket.class, 12L));
        });
        check(Shared.class, 1, delete ? null : "after");
    }

    @Test
    public void decimalWithSecondPredicate() {
        warm(Cost.class);
        factory.runInTransaction(em -> {
            var cb = em.getCriteriaBuilder();
            var u = cb.createCriteriaUpdate(Cost.class);
            var root = u.from(Cost.class);
            var cost = new Cost();
            cost.id = new BigDecimal("1.2");
            u.set("label", "after").where(root.in(List.of(cost)), cb.equal(root.get("label"), "before"));
            assertEquals(1, em.createQuery(u).executeUpdate());
        });
        check(Cost.class, 1, "after");
    }

    @Test public void binaryUpdate() { binary(false); }
    @Test public void binaryDelete() { binary(true); }

    private void binary(boolean delete) {
        warm(Binary.class);
        factory.runInTransaction(em -> {
            String op = delete ? "DELETE FROM Review3561Binary p" : "UPDATE Review3561Binary p SET p.label='after'";
            assertEquals(1, em.createQuery(op + " WHERE p.department=:v")
                    .setParameter("v", em.find(IsolatedDepartment.class, 11L)).executeUpdate());
        });
        check(Binary.class, 1, delete ? null : "after");
    }

    @Test public void swapUpdate() { competingWrite(false, true); }
    @Test public void swapDelete() { competingWrite(true, true); }
    @Test public void changedCount() { competingWrite(false, false); }

    // Stop the first writer at the JDBC call, after any ID query. A separate EntityManager
    // commits the relationship change here, with no sleeps or timing assumptions.
    private void competingWrite(boolean delete, boolean swap) {
        warm(ProtectedRelatedItem.class);
        var events = factory.unwrap(JpaEntityManagerFactory.class).getServerSession().getEventManager();
        var ran = new AtomicBoolean();
        var listener = new SessionEventAdapter() {
            @Override public void preExecuteCall(SessionEvent event) {
                if (!(event.getCall() instanceof DatabaseCall call) || call.getSQLString() == null
                        || !call.getSQLString().stripLeading().toUpperCase(Locale.ROOT).startsWith(delete ? "DELETE " : "UPDATE ")
                        || !ran.compareAndSet(false, true)) return;
                factory.runInTransaction(other -> {
                    if (swap) other.find(ProtectedRelatedItem.class, 1L).setDepartment(other.find(IsolatedDepartment.class, 12L));
                    other.find(ProtectedRelatedItem.class, 2L).setDepartment(other.find(IsolatedDepartment.class, 11L));
                });
                assertEquals("before", read(ProtectedRelatedItem.class, 2));
            }
        };
        events.addListener(listener);
        try {
            factory.runInTransaction(em -> {
                var values = new ArrayList<>(List.of(em.find(IsolatedDepartment.class, 11L)));
                String op = delete ? "DELETE FROM ProtectedRelatedItem p" : "UPDATE ProtectedRelatedItem p SET p.label='after'";
                assertEquals(swap ? 1 : 2, em.createQuery(op + " WHERE p.department IN :v")
                        .setParameter("v", values).executeUpdate());
                if (!swap) values.set(0, em.find(IsolatedDepartment.class, 12L));
            });
        } finally {
            events.removeListener(listener);
        }
        assertTrue(ran.get());
        check(ProtectedRelatedItem.class, swap ? 2 : 1, delete ? null : "after");
    }

    @Test public void inheritedTargetInCache() {
        try (var em = factory.createEntityManager()) {
            assertEquals("dept", em.find(Holder.class, 1L).unit.name);
        }
        var cache = factory.unwrap(JpaEntityManagerFactory.class).getServerSession().getIdentityMapAccessor();
        var criteria = new ExpressionBuilder(Holder.class).get("unit").get("name").equal("missing");
        assertTrue(cache.getAllFromIdentityMap(criteria, Holder.class, null,
                InMemoryQueryIndirectionPolicy.SHOULD_THROW_INDIRECTION_EXCEPTION).isEmpty());
    }

    @Test public void conformEmbeddedRelationship() {
        try (var em = factory.createEntityManager()) {
            var moved = em.find(Holder.class, 1L);
            moved.details.department = em.find(IsolatedDepartment.class, 12L);
            var rows = em.createQuery("SELECT h FROM Review3561Holder h WHERE h.details.department.id=:id", Holder.class)
                    .setParameter("id", 12L).setFlushMode(FlushModeType.COMMIT)
                    .setHint(QueryHints.CACHE_USAGE, CacheUsage.ConformResultsInUnitOfWork).getResultList();
            assertTrue("Conforming query omitted the locally changed relationship", rows.contains(moved));
            assertEquals(2, rows.size());
        }
    }

    @Test public void nullNotIn() {
        factory.runInTransaction(em -> em.find(Shared.class, 1L).bucket = null);
        try (var em = factory.createEntityManager()) {
            assertNull(em.find(Shared.class, 1L).bucket);
            var rows = em.createQuery("SELECT s FROM Review3561Shared s WHERE s.bucket NOT IN :v", Shared.class)
                    .setParameter("v", List.of(em.find(Bucket.class, 12L))).setFlushMode(FlushModeType.COMMIT)
                    .setHint(QueryHints.CACHE_USAGE, CacheUsage.ConformResultsInUnitOfWork).getResultList();
            assertTrue("NOT IN should exclude the null relationship", rows.isEmpty());
        }
    }
}
