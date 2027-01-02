package org.eclipse.persistence.jpa.test.cache;

import static org.junit.Assert.*;

import jakarta.persistence.*;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.test.cache.model.IsolatedDepartment;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedRelatedItem;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.*;
import org.junit.runner.RunWith;

import java.math.BigDecimal;
import java.util.*;

@RunWith(EmfRunner.class)
@SuppressWarnings("removal")
public class BulkEdgeChecks {
    @Entity(name = "EdgeUnit")
    @Table(name = "EXTRA61_UNIT")
    @Cache(isolation = CacheIsolationType.ISOLATED)
    public static class Unit {
        @Id public long id;
        public String name;
    }

    @Entity(name = "EdgeBase")
    @Table(name = "EXTRA61_BASE")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    @Inheritance(strategy = InheritanceType.SINGLE_TABLE)
    public static class Base {
        @Id public long id;
        public String label;
        @ManyToOne public Unit department;
    }

    @Entity(name = "EdgeSub")
    public static class Sub extends Base {}

    @Entity(name = "EdgeBucket")
    @Table(name = "EXTRA61_BUCKET")
    @Cache(isolation = CacheIsolationType.SHARED)
    public static class Bucket {
        @Id public long id;
    }

    @Entity(name = "EdgeShared")
    @Table(name = "EXTRA61_SHARED")
    @Cache(isolation = CacheIsolationType.SHARED)
    public static class Shared {
        @Id public long id;
        public String label;
        @ManyToOne public Bucket bucket;
    }

    @Entity(name = "EdgePrice")
    @Table(name = "EXTRA61_PRICE")
    @Cache(isolation = CacheIsolationType.SHARED)
    public static class Price {
        @Id
        @Column(precision = 9, scale = 2)
        public BigDecimal id;

        public String label;
    }

    @Entity(name = "EdgeTeam")
    @Table(name = "EXTRA61_TEAM")
    @Cache(isolation = CacheIsolationType.ISOLATED)
    public static class Team {
        @Id public UUID id;
        public String name;
    }

    @Entity(name = "EdgeRow")
    @Table(name = "EXTRA61_ROW")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Row {
        @Id public long id;
        public String label;
        @ManyToOne public Team team;
        @ManyToOne public Price price;
    }

    @Emf(
            name = "edgeChecks",
            createTables = DDLGen.DROP_CREATE,
            classes = {
                Base.class,
                Sub.class,
                Unit.class,
                IsolatedDepartment.class,
                ProtectedRelatedItem.class,
                Bucket.class,
                Shared.class,
                Team.class,
                Price.class,
                Row.class
            })
    private EntityManagerFactory factory;

    private static UUID teamId(long id) {
        return new UUID(1L, id);
    }

    @Before
    public void seed() {
        factory.runInTransaction(
                em -> {
                    for (String name :
                            List.of(
                                    "EdgeBase",
                                    "EdgeUnit",
                                    "ProtectedRelatedItem",
                                    "IsolatedDepartment",
                                    "EdgeShared",
                                    "EdgeBucket",
                                    "EdgeRow",
                                    "EdgeTeam",
                                    "EdgePrice"))
                        em.createQuery("DELETE FROM " + name).executeUpdate();
                    for (long i = 1; i <= 3; i++) {
                        var unit = new Unit();
                        unit.id = 10 + i;
                        em.persist(unit);
                        var d = new IsolatedDepartment();
                        d.setId(10 + i);
                        em.persist(d);
                        var b = new Bucket();
                        b.id = 10 + i;
                        em.persist(b);
                        if (i == 3) break;
                        var p = new ProtectedRelatedItem();
                        p.setId(i);
                        p.setLabel("before");
                        p.setDepartment(d);
                        em.persist(p);
                        Base s = i == 1 ? new Sub() : new Base();
                        s.id = i;
                        s.label = "before";
                        s.department = unit;
                        em.persist(s);
                        var h = new Shared();
                        h.id = i;
                        h.label = "before";
                        h.bucket = b;
                        em.persist(h);
                        var r = new Row();
                        r.id = i;
                        r.label = "before";
                        r.team = new Team();
                        r.team.id = teamId(i);
                        em.persist(r.team);
                        r.price = new Price();
                        r.price.id = new BigDecimal(i == 1 ? "1.20" : "1.10");
                        r.price.label = "before";
                        em.persist(r.price);
                        em.persist(r);
                    }
                });
        factory.getCache().evictAll();
    }

    private String read(Class<?> type, long id) {
        try (var em = factory.createEntityManager()) {
            Object key =
                    type == Price.class
                            ? new BigDecimal(id == 1 ? "1.20" : "1.10")
                            : Long.valueOf(id);
            Object p = em.find(type, key);
            if (p == null) return null;
            if (p instanceof ProtectedRelatedItem x) return x.getLabel();
            if (p instanceof Base x) return x.label;
            if (p instanceof Shared x) return x.label;
            if (p instanceof Price x) return x.label;
            return ((Row) p).label;
        }
    }

    private void warm(Class<?> type) {
        assertEquals("before", read(type, 1));
        assertEquals("before", read(type, 2));
    }

    private void verify(Class<?> type, String expected) {
        String cached = read(type, 1);
        String other = read(type, 2);
        factory.getCache().evictAll();
        assertEquals("database row", expected, read(type, 1));
        assertEquals("database sibling", "before", read(type, 2));
        assertEquals("cached sibling", "before", other);
        assertEquals("fresh EM before eviction", expected, cached);
    }

    @Test
    public void moveSubtype() {
        warm(Base.class);
        factory.runInTransaction(
                em -> {
                    Base p = em.find(Base.class, 1L);
                    assertTrue(p instanceof Sub);
                    assertEquals(
                            1,
                            em.createQuery(
                                            "UPDATE EdgeBase i SET i.label='after' WHERE"
                                                + " i.department IN :v")
                                    .setParameter("v", List.of(em.find(Unit.class, 11L)))
                                    .executeUpdate());
                    p.department = em.find(Unit.class, 13L);
                });
        verify(Base.class, "after");
    }

    @Test
    public void moveShared() {
        warm(Shared.class);
        factory.runInTransaction(
                em -> {
                    var p = em.find(Shared.class, 1L);
                    assertEquals(
                            1,
                            em.createQuery(
                                            "UPDATE EdgeShared i SET i.label='after' WHERE i.bucket"
                                                + " IN :v")
                                    .setParameter("v", List.of(em.find(Bucket.class, 11L)))
                                    .executeUpdate());
                    p.bucket = em.find(Bucket.class, 13L);
                });
        verify(Shared.class, "after");
    }

    private void reuseList(boolean delete) {
        warm(ProtectedRelatedItem.class);
        factory.runInTransaction(
                em -> {
                    var ids = new ArrayList<>(List.of(em.find(IsolatedDepartment.class, 11L)));
                    String op =
                            delete
                                    ? "DELETE FROM ProtectedRelatedItem i"
                                    : "UPDATE ProtectedRelatedItem i SET i.label='after'";
                    assertEquals(
                            1,
                            em.createQuery(op + " WHERE i.department IN :v")
                                    .setParameter("v", ids)
                                    .executeUpdate());
                    ids.set(0, em.find(IsolatedDepartment.class, 12L));
                });
        verify(ProtectedRelatedItem.class, delete ? null : "after");
    }

    @Test
    public void reusedListUpdate() {
        reuseList(false);
    }

    @Test
    public void reusedListDelete() {
        reuseList(true);
    }

    private static Price price(String id) {
        Price p = new Price();
        p.id = new BigDecimal(id);
        return p;
    }

    private void byTeamOrPrice(boolean team, boolean delete) {
        warm(Row.class);
        factory.runInTransaction(
                em -> {
                    String op =
                            delete
                                    ? "DELETE FROM EdgeRow i"
                                    : "UPDATE EdgeRow i SET i.label='after'";
                    Object target = team ? em.find(Team.class, teamId(1)) : price("1.2");
                    assertEquals(
                            1,
                            em.createQuery(op + " WHERE i." + (team ? "team" : "price") + " IN :v")
                                    .setParameter("v", List.of(target))
                                    .executeUpdate());
                });
        verify(Row.class, delete ? null : "after");
    }

    @Test
    public void uuidUpdate() {
        byTeamOrPrice(true, false);
    }

    @Test
    public void uuidDelete() {
        byTeamOrPrice(true, true);
    }

    @Test
    public void decimalUpdate() {
        byTeamOrPrice(false, false);
    }

    @Test
    public void decimalDelete() {
        byTeamOrPrice(false, true);
    }

    @Test
    public void decimalRootCriteria() {
        warm(Price.class);
        factory.runInTransaction(
                em -> {
                    var cb = em.getCriteriaBuilder();
                    var u = cb.createCriteriaUpdate(Price.class);
                    var root = u.from(Price.class);
                    u.set("label", "after").where(root.in(List.of(price("1.2"))));
                    assertEquals(1, em.createQuery(u).executeUpdate());
                });
        verify(Price.class, "after");
    }

    private void partial(boolean refill) {
        if (!refill) warm(ProtectedRelatedItem.class);
        try (var em = factory.createEntityManager()) {
            var q =
                    em.createQuery(
                                    "SELECT p FROM ProtectedRelatedItem p WHERE p.id=1",
                                    ProtectedRelatedItem.class)
                            .setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, "label");
            if (!refill) q.setHint(QueryHints.REFRESH, true);
            assertEquals("before", q.getSingleResult().getLabel());
        }
        if (refill)
            factory.runInTransaction(
                    em ->
                            assertEquals(
                                    1,
                                    em.createQuery(
                                                    "UPDATE ProtectedRelatedItem i SET"
                                                        + " i.department=:d WHERE i.id=1")
                                            .setParameter(
                                                    "d", em.find(IsolatedDepartment.class, 13L))
                                            .executeUpdate()));
        assertEquals("before", read(ProtectedRelatedItem.class, 1));
        factory.runInTransaction(
                em ->
                        assertEquals(
                                1,
                                em.createQuery(
                                                "UPDATE ProtectedRelatedItem i SET i.label='after'"
                                                    + " WHERE i.department IN :v")
                                        .setParameter(
                                                "v",
                                                List.of(
                                                        em.find(
                                                                IsolatedDepartment.class,
                                                                refill ? 13L : 11L)))
                                        .executeUpdate()));
        verify(ProtectedRelatedItem.class, "after");
    }

    @Test
    public void partialRefresh() {
        partial(false);
    }

    @Test
    public void partialRefill() {
        partial(true);
    }

    @Test
    public void overlappingContexts() {
        warm(ProtectedRelatedItem.class);
        try (var a = factory.createEntityManager()) {
            var r = a.find(ProtectedRelatedItem.class, 1L);
            assertEquals(11L, r.getDepartment().getId());
            factory.runInTransaction(
                    b ->
                            b.find(ProtectedRelatedItem.class, 1L)
                                    .setDepartment(b.find(IsolatedDepartment.class, 13L)));
            a.getTransaction().begin();
            r.setLabel("interim");
            a.getTransaction().commit();
        }
        factory.runInTransaction(
                em ->
                        assertEquals(
                                1,
                                em.createQuery(
                                                "UPDATE ProtectedRelatedItem i SET i.label='after'"
                                                    + " WHERE i.department IN :v")
                                        .setParameter(
                                                "v",
                                                List.of(em.find(IsolatedDepartment.class, 13L)))
                                        .executeUpdate()));
        verify(ProtectedRelatedItem.class, "after");
    }

    @Test
    public void cacheLookup() {
        warm(Base.class);
        var cache =
                factory.unwrap(org.eclipse.persistence.jpa.JpaEntityManagerFactory.class)
                        .getServerSession()
                        .getIdentityMapAccessor();
        var criteria =
                new org.eclipse.persistence.expressions.ExpressionBuilder(Base.class)
                        .get("department")
                        .get("name")
                        .equal("missing");
        assertTrue(
                cache.getAllFromIdentityMap(
                                criteria,
                                Base.class,
                                null,
                                org.eclipse.persistence.queries.InMemoryQueryIndirectionPolicy
                                        .SHOULD_THROW_INDIRECTION_EXCEPTION)
                        .isEmpty());
    }

    @Test
    public void noRows() {
        warm(ProtectedRelatedItem.class);
        var cache =
                factory.unwrap(org.eclipse.persistence.jpa.JpaEntityManagerFactory.class)
                        .getServerSession()
                        .getIdentityMapAccessor();
        assertTrue(cache.isValid(2L, ProtectedRelatedItem.class));
        factory.runInTransaction(
                em -> {
                    assertEquals(
                            0,
                            em.createQuery(
                                            "UPDATE ProtectedRelatedItem i SET i.label='after'"
                                                + " WHERE i.id = 404")
                                    .executeUpdate());
                    em.find(ProtectedRelatedItem.class, 1L).setLabel("after");
                });
        assertTrue(
                "Unrelated owner invalidated after a zero-row UPDATE",
                cache.isValid(2L, ProtectedRelatedItem.class));
        verify(ProtectedRelatedItem.class, "after");
    }

    @Test
    public void partialRelationship() {
        warm(ProtectedRelatedItem.class);
        try (var em = factory.createEntityManager()) {
            assertEquals(
                    "before",
                    em.createQuery(
                                    "SELECT i FROM ProtectedRelatedItem i WHERE i.id=1",
                                    ProtectedRelatedItem.class)
                            .setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, "label")
                            .setHint(QueryHints.REFRESH, true)
                            .getSingleResult()
                            .getLabel());
        }
        try (var em = factory.createEntityManager()) {
            var r = em.find(ProtectedRelatedItem.class, 1L);
            var cached = r.getDepartment();
            factory.getCache().evictAll();
            try (var check = factory.createEntityManager()) {
                assertEquals(
                        11L, check.find(ProtectedRelatedItem.class, 1L).getDepartment().getId());
            }
            assertNotNull("missing department after label-only refresh", cached);
            assertEquals(11L, cached.getId());
        }
    }

    @Test
    public void rollback() {
        warm(ProtectedRelatedItem.class);
        try (var em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try {
                int count =
                        em.createQuery(
                                        "UPDATE ProtectedRelatedItem i SET i.label='after' WHERE"
                                            + " i.department IN :v")
                                .setParameter("v", List.of(em.find(IsolatedDepartment.class, 11L)))
                                .executeUpdate();
                assertEquals(1, count);
            } finally {
                em.getTransaction().rollback();
            }
        }
        verify(ProtectedRelatedItem.class, "before");
    }

    @Test
    public void reusedStatement() {
        warm(ProtectedRelatedItem.class);
        factory.runInTransaction(
                em -> {
                    var q =
                            em.createQuery(
                                    "UPDATE ProtectedRelatedItem i SET i.label='after' WHERE"
                                        + " i.department IN :v");
                    assertEquals(
                            1,
                            q.setParameter("v", List.of(em.find(IsolatedDepartment.class, 11L)))
                                    .executeUpdate());
                    assertEquals(
                            0,
                            q.setParameter("v", List.of(em.find(IsolatedDepartment.class, 13L)))
                                    .executeUpdate());
                });
        verify(ProtectedRelatedItem.class, "after");
    }

    @Test
    public void changingThePredicateColumn() {
        warm(ProtectedRelatedItem.class);
        factory.runInTransaction(
                em -> {
                    var move =
                            em.createQuery(
                                    "UPDATE ProtectedRelatedItem i SET i.department=:d,"
                                        + " i.label='after' WHERE i.department IN :v");
                    assertEquals(
                            1,
                            move.setParameter("v", List.of(em.find(IsolatedDepartment.class, 11L)))
                                    .setParameter("d", em.find(IsolatedDepartment.class, 12L))
                                    .executeUpdate());
                });
        verify(ProtectedRelatedItem.class, "after");
    }

    @Test
    public void moreThanOneOwner() {
        warm(ProtectedRelatedItem.class);
        factory.runInTransaction(
                em -> {
                    var q =
                            em.createQuery(
                                    "UPDATE ProtectedRelatedItem i SET i.label='after' WHERE"
                                        + " i.department IN :v");
                    assertEquals(
                            2,
                            q.setParameter(
                                            "v",
                                            List.of(
                                                    em.find(IsolatedDepartment.class, 11L),
                                                    em.find(IsolatedDepartment.class, 12L)))
                                    .executeUpdate());
                });
        for (long i = 1; i <= 2; i++) assertEquals("after", read(ProtectedRelatedItem.class, i));
        factory.getCache().evictAll();
        for (long i = 1; i <= 2; i++) assertEquals("after", read(ProtectedRelatedItem.class, i));
    }
}
