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
package org.eclipse.persistence.jpa.entityagent;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import jakarta.persistence.Cacheable;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PostLoad;
import jakarta.persistence.Subgraph;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.annotations.Customizer;
import org.eclipse.persistence.annotations.Noncacheable;
import org.eclipse.persistence.annotations.ReadTransformer;
import org.eclipse.persistence.annotations.Transformation;
import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.history.AsOfClause;
import org.eclipse.persistence.history.HistoryPolicy;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.framework.SQLCallListener;
import org.eclipse.persistence.mappings.foundation.AbstractTransformationMapping;
import org.eclipse.persistence.mappings.transformers.AttributeTransformer;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.sessions.DataRecord;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.server.ClientSession;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Entities with a protected cache were built from themselves instead of from the row if there is no cached instance:
 * always in an entity agent, and in a read-only query for subclasses that are not cached.
 */
@RunWith(EmfRunner.class)
public class TestEntityAgentProtectedCache {

    @Emf(createTables = DDLGen.DROP_CREATE,
            classes = {Guarded.class, Address.class, City.class, Price.class, Line.class, Partner.class, PairA.class,
                    PairB.class, Keyed.class, PairId.class, Uncached.class, Owner.class, Holder.class, Shape.class, Circle.class, Contact.class,
                    Place.class, Spot.class, Common.class, Past.class, Street.class, PastRow.class},
            properties = @Property(name = "jakarta.persistence.validation.mode", value = "NONE"))
    private EntityManagerFactory emf;

    @SQLCallListener
    private List<String> sql;

    @Before
    public void insertRows() {
        emf.runInTransaction(em -> {
            Partner partner = new Partner(1, "partner");
            Partner other = new Partner(2, "other");
            em.persist(partner);
            em.persist(other);
            Guarded guarded = new Guarded();
            guarded.id = 1;
            guarded.name = "guarded";
            guarded.address.street = "street";
            guarded.address.city.name = "city";
            guarded.address.partner = other;
            guarded.price = new Price(12, "EUR");
            guarded.eager = partner;
            guarded.lazy = other;
            guarded.uncachedReference = other;
            guarded.tags.add("tag");
            guarded.marks.put("mark", 5);
            Line line = new Line();
            line.id = 10;
            line.content = "line";
            line.owner = guarded;
            guarded.lines.add(line);
            em.persist(guarded);

            PairA a = new PairA();
            PairB b = new PairB();
            a.id = 1;
            a.name = "a";
            a.other = b;
            b.id = 2;
            b.name = "b";
            b.other = a;
            em.persist(b);
            em.persist(a);

            Keyed keyed = new Keyed();
            keyed.id = new PairId(3, 4);
            keyed.name = "keyed";
            em.persist(keyed);

            Uncached uncached = new Uncached();
            uncached.id = 1;
            uncached.name = "uncached";
            em.persist(uncached);
            Owner owner = new Owner();
            owner.id = 1;
            owner.name = "owner";
            owner.uncached = uncached;
            em.persist(owner);
            Holder holder = new Holder();
            holder.id = 1;
            holder.name = "holder";
            holder.partner = partner;
            em.persist(holder);

            Circle circle = new Circle();
            circle.id = 1;
            circle.name = "circle";
            circle.address.street = "street";
            circle.partner = partner;
            circle.tags.add("tag");
            circle.radius = 7;
            circle.contact = new Contact();
            circle.contact.phone = "phone";
            circle.contact.mails = new ArrayList<>(List.of("mail"));
            circle.place = new Place("zip", "code", "x", "y");
            em.persist(circle);
            Shape shape = new Shape();
            shape.id = 2;
            shape.name = "shape";
            shape.tags.add("tag");
            shape.contact = new Contact();
            shape.contact.mails = new ArrayList<>(List.of("mail"));
            shape.place = new Place("zip", "code", "x", "y");
            em.persist(shape);
            Common common = new Common();
            common.id = 1;
            common.name = "common";
            common.place = new Place("zip", "code", "x", "y");
            em.persist(common);

            Past past = new Past();
            past.id = 1;
            past.name = "today";
            past.address.street = "today";
            em.persist(past);
            PastRow row = new PastRow();
            row.id = 1;
            row.name = "past";
            row.street = "past";
            row.validFrom = Timestamp.valueOf("2001-01-01 00:00:00");
            row.validTo = Timestamp.valueOf("2002-01-01 00:00:00");
            em.persist(row);
        });
    }

    @After
    public void deleteRows() {
        emf.runInTransaction(em -> {
            for (Class<?> type : List.of(Guarded.class, PairA.class, Keyed.class, Owner.class, Uncached.class,
                    Holder.class, Shape.class, Common.class, Past.class, PastRow.class, Partner.class)) {
                em.createQuery("select e from AgentPC" + type.getSimpleName() + " e", type).getResultList().forEach(em::remove);
                em.flush();
            }
        });
    }

    @Test
    public void getAndFind() {
        inAgent(agent -> {
            checkGuarded(agent.get(Guarded.class, 1));
            checkGuarded(agent.find(Guarded.class, 1));
            checkGuarded(agent.getMultiple(Guarded.class, List.of(1)).get(0));
        });
    }

    @Test
    public void queries() {
        inAgent(agent -> {
            checkGuarded(agent.createQuery("select g from AgentPCGuarded g", Guarded.class).getSingleResult());
            checkGuarded(agent.createQuery("select l.owner from AgentPCLine l", Guarded.class).getSingleResult());
            Object[] row = agent.createQuery("select g, g.name from AgentPCGuarded g", Object[].class).getSingleResult();
            checkGuarded((Guarded) row[0]);
            checkGuarded(agent.createQuery("select g from AgentPCGuarded g", Guarded.class)
                    .setHint(QueryHints.BATCH, "g.eager").getResultList().get(0));
        });
    }

    @Test
    public void relationships() {
        inAgent(agent -> {
            Guarded joined = agent.createQuery("select g from AgentPCGuarded g join fetch g.lines", Guarded.class).getSingleResult();
            checkGuarded(joined);
            checkLines(joined);

            Guarded fetched = agent.get(Guarded.class, 1);
            agent.fetch(fetched.lines);
            agent.fetch(fetched.tags);
            agent.fetch(fetched.marks);
            assertEquals(1, fetched.lines.size());
            assertEquals("line", fetched.lines.get(0).content);
            assertEquals(List.of("tag"), new ArrayList<>(fetched.tags));
            assertEquals(Integer.valueOf(5), fetched.marks.get("mark"));

            EntityGraph<Guarded> graph = agent.createEntityGraph(Guarded.class);
            graph.addAttributeNodes("name", "lines");
            Guarded loaded = agent.find(graph, 1);
            assertEquals("guarded", loaded.name);
            checkLines(loaded);
        });
    }

    @Test
    public void eagerCycle() {
        inAgent(agent -> {
            PairA a = agent.get(PairA.class, 1);
            assertEquals("a", a.name);
            assertEquals("b", a.other.name);
            assertSame(a, a.other.other);
        });
    }

    @Test
    public void refreshReadsTheRow() {
        inAgent(agent -> {
            Guarded guarded = agent.get(Guarded.class, 1);
            guarded.name = "changed";
            guarded.address.street = "changed";
            agent.refresh(guarded);
            checkGuarded(guarded);
        });
    }

    /** The id was known, so the update found the row and set the other columns to null. */
    @Test
    public void updateKeepsTheRow() {
        PairId id = new PairId(3, 4);
        emf.runInTransaction(EntityAgent.class, agent -> {
            Keyed keyed = agent.get(Keyed.class, id);
            assertEquals("keyed", keyed.name);
            agent.update(keyed);
        });
        emf.getCache().evictAll();
        assertEquals("keyed", emf.callInTransaction(em -> em.find(Keyed.class, id).name));
    }

    /** Without a setting of its own, a cached entity is protected if it refers to an entity that is not cached. */
    @Test
    public void protectedBecauseOfReference() {
        assertProtected(Owner.class);
        assertProtected(Holder.class);
        inAgent(agent -> {
            Owner owner = agent.get(Owner.class, 1);
            assertEquals(1, owner.id);
            assertEquals("owner", owner.name);
            assertEquals("uncached", owner.uncached.name);
            Holder holder = agent.get(Holder.class, 1);
            assertEquals(1, holder.id);
            assertEquals("holder", holder.name);
            assertEquals("partner", holder.partner.name);
        });
    }

    @Test
    public void subclassThatIsNotCached() {
        assertProtected(Shape.class);
        assertTrue(descriptor(Circle.class).getCachePolicy().isIsolated());
        inAgent(agent -> {
            Shape circle = agent.get(Shape.class, 1);
            checkCircle(circle, "circle", "street");
            agent.fetch(circle.contact.mails);
            assertEquals(List.of("mail"), new ArrayList<>(circle.contact.mails));
            checkCircle(agent.createQuery("select s from AgentPCShape s where s.id = 1", Shape.class).getSingleResult(), "circle", "street");
        });
    }

    /** The attributes of the superclass were empty, and a refresh kept the old values. */
    @Test
    public void readOnlyQueryForSubclassThatIsNotCached() {
        try (EntityManager em = emf.createEntityManager()) {
            Shape circle = findReadOnly(em, false);
            checkCircle(circle, "circle", "street");
            assertEquals(List.of("mail"), new ArrayList<>(circle.contact.mails));
            Spot spot = circle.place.spot;
            emf.runInTransaction(other -> {
                other.createQuery("update AgentPCCircle c set c.name = 'new', c.address.street = 'new'").executeUpdate();
            });
            assertSame(circle, findReadOnly(em, true));
            checkCircle(circle, "new", "new");
            assertSame(spot, circle.place.spot);
        }
    }

    /** A second read of the same object must keep what the first one read, also in a nested embeddable. */
    @Test
    public void readOnlyQueriesWithTwoFetchGraphs() {
        for (Map.Entry<Class<?>, Integer> entity : List.<Map.Entry<Class<?>, Integer>>of(
                Map.entry(Shape.class, 1), Map.entry(Shape.class, 2), Map.entry(Common.class, 1))) {
            for (boolean cached : new boolean[] {false, true}) {
                emf.getCache().evictAll();
                if (cached) {
                    emf.runInTransaction(em -> {
                        em.find(entity.getKey(), entity.getValue());
                    });
                }
                try (EntityManager em = emf.createEntityManager()) {
                    Place first = findPlace(em, entity.getKey(), entity.getValue(), "name", "zip", "x");
                    assertEquals("zip", first.zip);
                    assertEquals("x", first.spot.x);
                    Place place = findPlace(em, entity.getKey(), entity.getValue(), "partner", "code", "y");
                    String message = entity + ", cached: " + cached;
                    assertEquals(message, "zip", place.zip);
                    assertEquals(message, "code", place.code);
                    assertEquals(message, "x", place.spot.x);
                    assertEquals(message, "y", place.spot.y);
                }
            }
        }
    }

    /** The insert put the entity and its collections into the cache, so the collections must not be read again. */
    @Test
    public void readOnlyQueryUsesTheCachedCollections() {
        emf.runInTransaction(em -> {
            Shape shape = em.find(Shape.class, 2);
            assertEquals(1, shape.tags.size());
            assertEquals(1, shape.contact.mails.size());
        });
        try (EntityManager em = emf.createEntityManager()) {
            sql.clear();
            Shape shape = em.createQuery("select s from AgentPCShape s where s.id = 2", Shape.class)
                    .setHint(QueryHints.READ_ONLY, HintValues.TRUE).getSingleResult();
            assertEquals(List.of("tag"), new ArrayList<>(shape.tags));
            assertEquals(List.of("mail"), new ArrayList<>(shape.contact.mails));
            assertEquals(sql.toString(), 1, sql.size());
        }
    }

    private static Place findPlace(EntityManager em, Class<?> type, int id, String attribute, String placeAttribute, String spotAttribute) {
        EntityGraph<?> graph = em.createEntityGraph(type);
        graph.addAttributeNodes(attribute);
        Subgraph<Place> place = graph.addSubgraph("place", Place.class);
        place.addAttributeNodes(placeAttribute);
        place.addSubgraph("spot", Spot.class).addAttributeNodes(spotAttribute);
        Object entity = em.createQuery("select e from AgentPC" + type.getSimpleName() + " e where e.id = " + id, type)
                .setHint(QueryHints.READ_ONLY, HintValues.TRUE).setHint(QueryHints.JPA_FETCH_GRAPH, graph).getSingleResult();
        return entity instanceof Shape shape ? shape.place : ((Common) entity).place;
    }

    @Test
    public void historicalSession() {
        assertProtected(Past.class);
        ClientSession client = emf.unwrap(ServerSession.class).acquireClientSession();
        try {
            Session session = client.acquireHistoricalSession(new AsOfClause(Timestamp.valueOf("2001-06-01 00:00:00")));
            try {
                List<?> result = (List<?>) session.executeQuery(new ReadAllQuery(Past.class));
                assertEquals(1, result.size());
                Past past = (Past) result.get(0);
                assertEquals(1, past.id);
                assertEquals("past", past.name);
                assertEquals("past", past.address.street);
            } finally {
                session.release();
            }
        } finally {
            client.release();
        }
    }

    private static Shape findReadOnly(EntityManager em, boolean refresh) {
        return em.createQuery("select s from AgentPCShape s where s.id = 1", Shape.class).setHint(QueryHints.READ_ONLY, HintValues.TRUE)
                .setHint(QueryHints.REFRESH, refresh ? HintValues.TRUE : HintValues.FALSE).getSingleResult();
    }

    /** Runs the check with an empty and with a filled shared cache, with and without a transaction. */
    private void inAgent(Consumer<EntityAgent> check) {
        for (boolean cached : new boolean[] {false, true}) {
            emf.getCache().evictAll();
            if (cached) {
                emf.runInTransaction(em -> {
                    em.find(Guarded.class, 1);
                    em.find(PairA.class, 1);
                    em.find(Owner.class, 1);
                    em.find(Holder.class, 1);
                    em.find(Shape.class, 1);
                });
            }
            try (EntityAgent agent = emf.createEntityAgent()) {
                check.accept(agent);
                agent.getTransaction().begin();
                check.accept(agent);
                agent.getTransaction().rollback();
            }
        }
    }

    private static void checkGuarded(Guarded guarded) {
        assertEquals(1, guarded.id);
        assertEquals("guarded", guarded.name);
        assertNotNull(guarded.version);
        assertEquals("guarded", guarded.loadedName);
        assertEquals("GUARDED", guarded.upperName);
        assertEquals("street", guarded.address.street);
        assertEquals("city", guarded.address.city.name);
        assertEquals("other", guarded.address.partner.name);
        assertEquals(new Price(12, "EUR"), guarded.price);
        assertEquals("partner", guarded.eager.name);
        assertEquals("other", guarded.uncachedReference.name);
    }

    private static void checkLines(Guarded guarded) {
        assertEquals(1, guarded.lines.size());
        assertEquals("line", guarded.lines.get(0).content);
        assertSame(guarded, guarded.lines.get(0).owner);
    }

    private static void checkCircle(Shape shape, String name, String street) {
        assertEquals(Circle.class, shape.getClass());
        assertEquals(1, shape.id);
        assertEquals(name, shape.name);
        assertEquals(street, shape.address.street);
        assertNull(shape.address.partner);
        assertEquals("partner", shape.partner.name);
        assertEquals("phone", shape.contact.phone);
        assertEquals("y", shape.place.spot.y);
        assertEquals(7, ((Circle) shape).radius);
    }

    private void assertProtected(Class<?> type) {
        assertTrue(type.getName(), descriptor(type).getCachePolicy().isProtectedIsolation());
    }

    private ClassDescriptor descriptor(Class<?> type) {
        return emf.unwrap(ServerSession.class).getDescriptor(type);
    }

    @Entity(name = "AgentPCGuarded")
    @Table(name = "AGENT_PC_GUARDED")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Guarded {
        @Id
        int id;
        String name;
        @Version
        Integer version;
        @Transformation
        @ReadTransformer(transformerClass = UpperName.class)
        String upperName;
        @Embedded
        Address address = new Address();
        @Embedded
        Price price;
        @ManyToOne
        Partner eager;
        @ManyToOne(fetch = FetchType.LAZY)
        Partner lazy;
        @ManyToOne
        @Noncacheable
        Partner uncachedReference;
        @ElementCollection
        @CollectionTable(name = "AGENT_PC_TAG")
        List<String> tags = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "AGENT_PC_MARK")
        @MapKeyColumn(name = "MARK_KEY")
        @Column(name = "MARK_VALUE")
        Map<String, Integer> marks = new HashMap<>();
        @OneToMany(mappedBy = "owner", cascade = CascadeType.ALL)
        List<Line> lines = new ArrayList<>();
        @Transient
        String loadedName;

        @PostLoad
        void loaded() {
            loadedName = name;
        }
    }

    public static class UpperName implements AttributeTransformer {
        @Override
        public void initialize(AbstractTransformationMapping mapping) {
        }

        @Override
        public Object buildAttributeValue(DataRecord row, Object object, Session session) {
            return ((String) row.get(new DatabaseField("NAME"))).toUpperCase();
        }
    }

    /** The initial values must not hide the ones of the row. */
    @Embeddable
    public static class Address {
        String street = "initial";
        @Embedded
        City city = new City();
        @ManyToOne
        @JoinColumn(name = "ADDRESS_PARTNER_ID")
        Partner partner;
    }

    @Embeddable
    public static class City {
        @Column(name = "CITY_NAME")
        String name = "initial";
    }

    @Embeddable
    public record Price(int amount, String currency) {
    }

    @Entity(name = "AgentPCLine")
    @Table(name = "AGENT_PC_LINE")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Line {
        @Id
        int id;
        String content;
        @ManyToOne
        Guarded owner;
    }

    @Entity(name = "AgentPCPartner")
    @Table(name = "AGENT_PC_PARTNER")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Partner {
        @Id
        int id;
        String name;

        public Partner() {
        }

        Partner(int id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    @Entity(name = "AgentPCPairA")
    @Table(name = "AGENT_PC_A")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class PairA {
        @Id
        int id;
        String name;
        @OneToOne(cascade = CascadeType.REMOVE)
        PairB other;
    }

    @Entity(name = "AgentPCPairB")
    @Table(name = "AGENT_PC_B")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class PairB {
        @Id
        int id;
        String name;
        @OneToOne(mappedBy = "other")
        PairA other;
    }

    @Entity(name = "AgentPCKeyed")
    @Table(name = "AGENT_PC_KEYED")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Keyed {
        @EmbeddedId
        PairId id;
        String name;
    }

    @Embeddable
    public static class PairId {
        int partOne;
        int partTwo;

        public PairId() {
        }

        PairId(int partOne, int partTwo) {
            this.partOne = partOne;
            this.partTwo = partTwo;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof PairId id && id.partOne == partOne && id.partTwo == partTwo;
        }

        @Override
        public int hashCode() {
            return Objects.hash(partOne, partTwo);
        }
    }

    @Entity(name = "AgentPCUncached")
    @Table(name = "AGENT_PC_UNCACHED")
    @Cacheable(false)
    public static class Uncached {
        @Id
        int id;
        String name;
    }

    @Entity(name = "AgentPCOwner")
    @Table(name = "AGENT_PC_OWNER")
    public static class Owner {
        @Id
        int id;
        String name;
        @ManyToOne
        Uncached uncached;
    }

    @Entity(name = "AgentPCHolder")
    @Table(name = "AGENT_PC_HOLDER")
    public static class Holder {
        @Id
        int id;
        String name;
        @ManyToOne
        @Noncacheable
        Partner partner;
    }

    @Entity(name = "AgentPCShape")
    @Table(name = "AGENT_PC_SHAPE")
    @Inheritance
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Shape {
        @Id
        int id;
        String name;
        @Embedded
        Address address = new Address();
        @ManyToOne
        Partner partner;
        @ElementCollection
        @CollectionTable(name = "AGENT_PC_SHAPE_TAG")
        List<String> tags = new ArrayList<>();
        @Embedded
        Contact contact;
        @Embedded
        Place place;
    }

    /** Without initial values. */
    @Embeddable
    public static class Contact {
        String phone;
        @ElementCollection
        @CollectionTable(name = "AGENT_PC_MAIL")
        List<String> mails;
    }

    @Embeddable
    public static class Place {
        String zip;
        String code;
        String unread;
        @Embedded
        Spot spot = new Spot();

        public Place() {
        }

        Place(String zip, String code, String x, String y) {
            this.zip = zip;
            this.code = code;
            spot.x = x;
            spot.y = y;
        }
    }

    @Embeddable
    public static class Spot {
        @Column(name = "SPOT_X")
        String x;
        @Column(name = "SPOT_Y")
        String y;
        @Column(name = "SPOT_Z")
        String unread;
    }

    /** The shared cache keeps this entity completely. */
    @Entity(name = "AgentPCCommon")
    @Table(name = "AGENT_PC_COMMON")
    public static class Common {
        @Id
        int id;
        String name;
        @ManyToOne
        Partner partner;
        @Embedded
        Place place;
    }

    @Entity(name = "AgentPCPast")
    @Table(name = "AGENT_PC_PAST")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    @Customizer(PastCustomizer.class)
    public static class Past {
        @Id
        int id;
        String name;
        @Embedded
        Street address = new Street();
    }

    @Embeddable
    public static class Street {
        String street = "initial";
    }

    /** The history table of {@link Past}. */
    @Entity(name = "AgentPCPastRow")
    @Table(name = "AGENT_PC_PAST_ROW")
    public static class PastRow {
        @Id
        int id;
        String name;
        String street;
        @Column(name = "VALID_FROM")
        Timestamp validFrom;
        @Column(name = "VALID_TO")
        Timestamp validTo;
    }

    public static class PastCustomizer implements DescriptorCustomizer {
        @Override
        public void customize(ClassDescriptor descriptor) {
            HistoryPolicy policy = new HistoryPolicy();
            policy.addHistoryTableName("AGENT_PC_PAST", "AGENT_PC_PAST_ROW");
            policy.addStartFieldName("VALID_FROM");
            policy.addEndFieldName("VALID_TO");
            policy.setShouldHandleWrites(false);
            descriptor.setHistoryPolicy(policy);
        }
    }

    @Entity(name = "AgentPCCircle")
    @Cacheable(false)
    public static class Circle extends Shape {
        int radius;
    }
}
