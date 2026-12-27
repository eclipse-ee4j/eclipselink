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

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.queries.ReportQuery;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/** A projected embeddable needs its own owner's key to read its collection. */
@RunWith(EmfRunner.class)
public class TestEmbeddableCollectionProjection {

    @Entity(name = "ProjectionOwner")
    @Table(name = "PROJ_OWNER")
    public static class ProjectionOwner {
        @Id
        @Column(name = "OWNER_KEY")
        public int id;
        @Embedded
        public ProjectionAddress address;
        @Embedded
        public DeliveryNote note;
        @Embedded
        public MailingList mailingList;
        @ElementCollection
        @CollectionTable(name = "PROJ_TAG")
        public Set<String> tags = new HashSet<>();
    }

    @Embeddable
    public static class DeliveryNote {
        String instructions;
    }

    @Embeddable
    public record MailingList(String listName,
            @ElementCollection(fetch = FetchType.LAZY)
            @CollectionTable(name = "PROJ_MEMBER", joinColumns = @JoinColumn(name = "OWNER_FK"))
            Set<String> members) {
    }

    @Embeddable
    public static class ProjectionAddress {
        public int houseNumber;
        public String streetName;
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "PROJ_RECIPIENT", joinColumns = @JoinColumn(name = "ADDRESS_FK"))
        public Set<String> recipients = new HashSet<>();
        @Embedded
        public ContactInfo contactInfo;
    }

    @Embeddable
    public static class ContactInfo {
        String label;
        @ElementCollection(fetch = FetchType.LAZY)
        @CollectionTable(name = "PROJ_CONTACT", joinColumns = @JoinColumn(name = "ADDRESS_FK"))
        public Set<String> contacts = new HashSet<>();
    }

    @Embeddable
    public record OwnerId(int region, int numberInRegion) {
    }

    @Entity(name = "CompositeProjectionOwner")
    @Table(name = "PROJ_COMPOSITE")
    public static class CompositeOwner {
        @EmbeddedId
        OwnerId id;
        @Embedded
        Profile profile;
    }

    @Embeddable
    public static class Profile {
        String description;
        @ElementCollection(fetch = FetchType.EAGER)
        @CollectionTable(name = "PROJ_ALIAS", joinColumns = {
                @JoinColumn(name = "REGION_FK", referencedColumnName = "REGION"),
                @JoinColumn(name = "NUMBER_FK", referencedColumnName = "NUMBERINREGION")})
        Set<String> aliases = new HashSet<>();
    }

    @Emf(createTables = DDLGen.DROP_CREATE, classes = {ProjectionOwner.class, ProjectionAddress.class,
            ContactInfo.class, DeliveryNote.class, MailingList.class, CompositeOwner.class, OwnerId.class, Profile.class})
    private EntityManagerFactory emf;
    private EntityManager em;

    @Before
    public void populate() {
        em = emf.createEntityManager();
        em.getTransaction().begin();
        persist(1, 180, "First", "Ada", "Ben");
        persist(2, 180, "First", "Cal");
        persist(3, 200, "Second").tags.addAll(Set.of("red", "blue"));
        em.flush();
        em.clear();
    }

    @After
    public void rollback() {
        if (em.getTransaction().isActive()) {
            em.getTransaction().rollback();
        }
        em.close();
    }

    private ProjectionOwner persist(int id, int number, String street, String... recipients) {
        ProjectionOwner owner = new ProjectionOwner();
        owner.id = id;
        owner.address = new ProjectionAddress();
        owner.address.houseNumber = number;
        owner.address.streetName = street;
        owner.address.recipients.addAll(List.of(recipients));
        owner.address.contactInfo = new ContactInfo();
        owner.address.contactInfo.label = "Home";
        owner.mailingList = new MailingList("Team", new HashSet<>(List.of(recipients)));
        em.persist(owner);
        return owner;
    }

    private List<Integer> ids(String jpql) {
        return em.createQuery(jpql, ProjectionOwner.class).getResultList().stream()
                .map(owner -> owner.id).sorted().toList();
    }

    @Test
    public void testImplicitCollectionPredicates() {
        assertEquals(List.of(1, 2), ids("FROM ProjectionOwner WHERE tags IS EMPTY"));
        assertEquals(List.of(3), ids("FROM ProjectionOwner WHERE tags IS NOT EMPTY ORDER BY id"));
        assertEquals(List.of(3), ids("FROM ProjectionOwner WHERE address.recipients IS EMPTY"));
        assertEquals(List.of(1, 2), ids("FROM ProjectionOwner WHERE address.recipients IS NOT EMPTY"));
    }

    @Test
    public void testQualifiedCollectionPredicates() {
        assertEquals(List.of(3), ids("SELECT p FROM ProjectionOwner p WHERE p.tags IS NOT EMPTY"));
        assertEquals(List.of(1, 2), ids("SELECT p FROM ProjectionOwner p WHERE p.address.recipients IS NOT EMPTY"));
        assertEquals(List.of(3), ids("FROM ProjectionOwner WHERE this.address.recipients IS EMPTY"));
        assertEquals(List.of(3), ids("SELECT address FROM ProjectionOwner address WHERE address.tags IS NOT EMPTY"));
        assertEquals(List.of(1, 2), ids("SELECT p FROM ProjectionOwner p WHERE EXISTS "
                + "(SELECT other FROM ProjectionOwner other WHERE other.id = p.id AND other.tags IS EMPTY)"));
    }

    @Test
    public void testExplicitThisInBulkCollectionPredicateValidation() {
        // Bulk statements qualify paths internally even when "this" was explicit.
        for (String statement : List.of("DELETE FROM ProjectionOwner WHERE ",
                "UPDATE ProjectionOwner SET address.houseNumber = 325 WHERE ")) {
            for (String root : List.of("this.", "THIS.", "ThIs.")) {
                assertNotNull(em.createStatement(statement + root + "tags IS EMPTY"));
                assertNotNull(em.createStatement(statement + root + "tags IS NOT EMPTY"));
            }
        }
    }

    @Test
    public void testBulkUpdateWithExplicitThisOnEmbeddedCollection() {
        assertEquals(2, em.createStatement("UPDATE ProjectionOwner SET address.houseNumber = 800 "
                + "WHERE THIS.address.recipients IS NOT EMPTY").execute());
        assertEquals(1, em.createStatement("UPDATE ProjectionOwner SET address.houseNumber = 900 "
                + "WHERE ThIs.address.recipients IS EMPTY").execute());
        assertEquals(List.of(1, 2), ids("SELECT p FROM ProjectionOwner p WHERE p.address.houseNumber = 800"));
        assertEquals(List.of(3), ids("SELECT p FROM ProjectionOwner p WHERE p.address.houseNumber = 900"));
    }

    @Test
    public void testBulkDeleteWithExplicitThisOnEmptyCollection() {
        persist(4, 210, "Third");
        em.flush();
        em.clear();
        assertEquals(1, em.createStatement("DELETE FROM ProjectionOwner WHERE id >= 3 AND THIS.tags IS EMPTY").execute());
        assertEquals(List.of(1, 2, 3), ids("SELECT p FROM ProjectionOwner p"));
    }

    @Test
    public void testInvalidCollectionPredicates() {
        for (String jpql : List.of("FROM ProjectionOwner WHERE id IS EMPTY",
                "FROM ProjectionOwner WHERE unknownAttribute IS EMPTY",
                "FROM ProjectionOwner WHERE address.streetName IS NOT EMPTY",
                "FROM ProjectionOwner WHERE address.unknownAttribute IS EMPTY",
                "SELECT p FROM ProjectionOwner p WHERE address.recipients IS EMPTY",
                "FROM ProjectionOwner WHERE EXISTS (SELECT p FROM ProjectionOwner p WHERE address.recipients IS EMPTY)")) {
            assertThrows(jpql, IllegalArgumentException.class, () -> em.createQuery(jpql, ProjectionOwner.class));
        }
    }

    @Test
    public void testImplicitProjectionWithRangeAndOrdering() {
        var query = em.createQuery("SELECT address FROM ProjectionOwner "
                + "WHERE address.houseNumber BETWEEN ?1 AND ?2 ORDER BY address.streetName, address.houseNumber, id",
                ProjectionAddress.class);
        List<ProjectionAddress> addresses = query.setParameter(1, 150).setParameter(2, 250).getResultList();
        assertEquals(3, addresses.size());
        assertEquals(Set.of("Ada", "Ben"), addresses.get(0).recipients);
        assertEquals(Set.of("Cal"), addresses.get(1).recipients);
        assertEquals(Set.of(), addresses.get(2).recipients);
        assertEquals("Second", query.setParameter(1, 190).getSingleResult().streetName);
    }

    public record Pair(ProjectionAddress first, ProjectionAddress second, Integer id) {
    }

    @Test
    public void testConstructorUsesEachAliasAndPreservesFollowingScalar() {
        var query = em.createQuery("SELECT a.address, b.address, b.id FROM ProjectionOwner a, ProjectionOwner b "
                + "WHERE a.id = :first AND b.id = :second", Pair.class);
        Pair pair = query.setParameter("first", 1).setParameter("second", 2).getSingleResult();
        assertEquals(Set.of("Ada", "Ben"), pair.first().recipients);
        assertEquals(Set.of("Cal"), pair.second().recipients);
        assertEquals(Integer.valueOf(2), pair.id());
    }

    @Test
    public void testPagedProjectionWithTwoOwnerKeys() {
        em.find(ProjectionOwner.class, 1).address.contactInfo.contacts.add("Ada");
        em.find(ProjectionOwner.class, 2).address.contactInfo.contacts.add("Ben");
        em.flush();
        em.clear();

        var query = em.createQuery("SELECT a.address.contactInfo, b.address.contactInfo "
                + "FROM ProjectionOwner a, ProjectionOwner b WHERE a.id = 1 AND b.id <= 2 ORDER BY b.id",
                Object[].class).setMaxResults(1);
        Object[] first = query.getSingleResult();
        assertEquals(Set.of("Ada"), ((ContactInfo) first[0]).contacts);
        assertEquals(Set.of("Ada"), ((ContactInfo) first[1]).contacts);
        Object[] second = query.setFirstResult(1).getSingleResult();
        assertEquals(Set.of("Ada"), ((ContactInfo) second[0]).contacts);
        assertEquals(Set.of("Ben"), ((ContactInfo) second[1]).contacts);
    }

    @Test
    public void testExplicitOwnerIdAndOrderByWithAdjacentNullAggregate() {
        List<Object[]> rows = em.createQuery("SELECT p.id, p.address, p.note, p.address.houseNumber "
                + "FROM ProjectionOwner p ORDER BY p.id", Object[].class).getResultList();
        assertEquals(3, rows.size());
        Object[] row = rows.get(1);
        assertEquals(4, row.length);
        assertEquals(2, row[0]);
        assertEquals(Set.of("Cal"), ((ProjectionAddress) row[1]).recipients);
        assertNull(row[2]);
        assertEquals(180, row[3]);
    }

    @Test
    public void testEntityAgentDetachesProjectedEmbeddables() {
        DeliveryNote note = new DeliveryNote();
        note.instructions = "Leave at door";
        em.find(ProjectionOwner.class, 1).note = note;
        em.getTransaction().commit();
        try (var agent = emf.createEntityAgent()) {
            var query = agent.createQuery("SELECT p.address FROM ProjectionOwner p WHERE p.id = 1",
                    ProjectionAddress.class);
            ProjectionAddress address = query.getSingleResult();
            assertEquals("First", address.streetName);
            assertEquals(Set.of("Ada", "Ben"), address.recipients);
            address.recipients.clear();
            assertEquals(Set.of("Ada", "Ben"), query.getSingleResult().recipients);
            DeliveryNote projected = agent.createQuery("SELECT p.note FROM ProjectionOwner p WHERE p.id = 1",
                    DeliveryNote.class).getSingleResult();
            assertEquals("Leave at door", projected.instructions);
        } finally {
            emf.runInTransaction(cleanup -> cleanup.createQuery("SELECT p FROM ProjectionOwner p", ProjectionOwner.class)
                    .getResultList().forEach(cleanup::remove));
        }
    }

    @Test
    public void testEntityAgentFetchesLazyCollectionFromProjection() {
        em.find(ProjectionOwner.class, 1).address.contactInfo.contacts.add("Ada");
        em.find(ProjectionOwner.class, 2).address.contactInfo.contacts.add("Ben");
        em.getTransaction().commit();
        try (var agent = emf.createEntityAgent()) {
            var query = agent.createQuery("SELECT p.address FROM ProjectionOwner p ORDER BY p.id", ProjectionAddress.class);
            var addresses = query.getResultList();
            assertEquals(Set.of("Ada"), agent.fetch(addresses.get(0).contactInfo.contacts));
            assertEquals(Set.of("Ben"), agent.fetch(addresses.get(1).contactInfo.contacts));
            assertEquals(Set.of(), agent.fetch(addresses.get(2).contactInfo.contacts));

            ContactInfo nested = agent.createQuery("SELECT p.address.contactInfo FROM ProjectionOwner p WHERE p.id = 2",
                    ContactInfo.class).getSingleResult();
            assertEquals("Home", nested.label);
            assertEquals(Set.of("Ben"), agent.fetch(nested.contacts));
        } finally {
            emf.runInTransaction(cleanup -> cleanup.createQuery("SELECT p FROM ProjectionOwner p", ProjectionOwner.class)
                    .getResultList().forEach(cleanup::remove));
        }
    }

    @Test
    public void testEntityAgentDetachesProjectedRecordCollection() {
        assertDetachedMailingList(agent -> agent.createQuery("SELECT p.mailingList FROM ProjectionOwner p WHERE p.id = 1",
                MailingList.class).getSingleResult());
    }

    @Test
    public void testEntityAgentFindDetachesRecordCollection() {
        assertDetachedMailingList(agent -> agent.find(ProjectionOwner.class, 1).mailingList);
    }

    @Test
    public void testEntityAgentQueryDetachesRecordCollection() {
        assertDetachedMailingList(agent -> agent.createQuery("SELECT p FROM ProjectionOwner p WHERE p.id = 1",
                ProjectionOwner.class).getSingleResult().mailingList);
    }

    private void assertDetachedMailingList(Function<EntityAgent, MailingList> read) {
        em.getTransaction().commit();
        try {
            MailingList list;
            try (var agent = emf.createEntityAgent()) {
                list = read.apply(agent);
                assertEquals("Team", list.listName());
            }
            assertThrows(IllegalStateException.class, list.members()::size);
            try (var other = emf.createEntityAgent()) {
                assertEquals(Set.of("Ada", "Ben"), other.fetch(list.members()));
            }
        } finally {
            emf.runInTransaction(cleanup -> cleanup.createQuery("SELECT p FROM ProjectionOwner p", ProjectionOwner.class)
                    .getResultList().forEach(cleanup::remove));
        }
    }

    @Test
    public void testEntityAgentProjectsRecordId() {
        assertRecordId(agent -> agent.createQuery("SELECT p.id FROM CompositeProjectionOwner p",
                OwnerId.class).getSingleResult());
    }

    @Test
    public void testEntityAgentFindWithRecordId() {
        assertRecordId(agent -> agent.find(CompositeOwner.class, new OwnerId(2, 7)).id);
    }

    @Test
    public void testEntityAgentQueryWithRecordId() {
        assertRecordId(agent -> agent.createQuery("SELECT p FROM CompositeProjectionOwner p",
                CompositeOwner.class).getSingleResult().id);
    }

    private void assertRecordId(Function<EntityAgent, OwnerId> read) {
        em.getTransaction().rollback();
        CompositeOwner owner = new CompositeOwner();
        owner.id = new OwnerId(2, 7);
        owner.profile = new Profile();
        owner.profile.description = "Owner";
        emf.runInTransaction(writer -> writer.persist(owner));
        try (var agent = emf.createEntityAgent()) {
            assertEquals(owner.id, read.apply(agent));
        } finally {
            emf.runInTransaction(cleanup -> cleanup.remove(cleanup.find(CompositeOwner.class, owner.id)));
        }
    }

    @Test
    public void testDistinctScalarDoesNotIncludeOwnerKey() {
        // Both first owners have the same street. An extra key would consume both SQL rows.
        assertEquals(List.of("First", "Second"), em.createQuery("SELECT DISTINCT p.address.streetName "
                + "FROM ProjectionOwner p ORDER BY p.address.streetName", String.class).setMaxResults(2).getResultList());
    }

    @Test
    public void testGroupByProjectedEmbeddable() {
        // All owners share the same contact label. The owner key is not a grouping column.
        Object[] row = em.createQuery("SELECT p.address.contactInfo, COUNT(p) FROM ProjectionOwner p "
                + "GROUP BY p.address.contactInfo", Object[].class).getSingleResult();
        assertEquals("Home", ((ContactInfo) row[0]).label);
        assertEquals(3L, row[1]);
        assertEquals("Home", em.createQuery("SELECT p.address.contactInfo FROM ProjectionOwner p "
                + "GROUP BY p.address.contactInfo HAVING COUNT(p) > 1", ContactInfo.class).getSingleResult().label);
        assertEquals(3, em.createQuery("SELECT p.address.contactInfo, COUNT(p) FROM ProjectionOwner p "
                + "GROUP BY p.address.contactInfo, p.id", Object[].class).getResultList().size());
    }

    @Test
    public void testCriteriaGroupByProjectedEmbeddable() {
        var cb = em.getCriteriaBuilder();
        var query = cb.createQuery(Object[].class);
        var owner = query.from(ProjectionOwner.class);
        var contact = owner.get("address").get("contactInfo");
        query.select(cb.array(contact, cb.count(owner))).groupBy(contact);
        Object[] row = em.createQuery(query).getSingleResult();
        assertEquals("Home", ((ContactInfo) row[0]).label);
        assertEquals(3L, row[1]);
    }

    @Test
    public void testDistinctProjectedEmbeddable() {
        String jpql = "SELECT DISTINCT p.address.contactInfo FROM ProjectionOwner p";
        assertEquals("Home", em.createQuery(jpql, ContactInfo.class).getSingleResult().label);
        assertEquals("Home", em.createQuery(jpql + " ORDER BY p.address.contactInfo.label", ContactInfo.class)
                .getSingleResult().label);
        List<Object[]> pairs = em.createQuery("SELECT DISTINCT p.address.contactInfo, p.address.streetName "
                + "FROM ProjectionOwner p ORDER BY p.address.streetName", Object[].class).getResultList();
        assertEquals(List.of("First", "Second"), pairs.stream().map(pair -> pair[1]).toList());
    }

    @Test
    public void testReportQueryWithInferredDistinct() {
        // Owners 1 and 2 have three recipients between them and the same contact label.
        var builder = new ExpressionBuilder();
        var query = new ReportQuery(ProjectionOwner.class, builder);
        query.addAttribute("contact", builder.get("address").get("contactInfo"));
        query.setSelectionCriteria(builder.get("address").anyOf("recipients").like("%"));
        query.setShouldReturnSingleAttribute(true);
        var session = em.unwrap(JpaEntityManager.class).getActiveSession();
        List<?> contacts = (List<?>) session.executeQuery(query);
        assertEquals(1, contacts.size());
        assertEquals("Home", ((ContactInfo) contacts.get(0)).label);
    }

    @Test
    public void testEntityAgentDistinctProjectedEmbeddable() {
        em.getTransaction().commit();
        try (var agent = emf.createEntityAgent()) {
            ContactInfo contact = agent.createQuery("SELECT DISTINCT p.address.contactInfo FROM ProjectionOwner p",
                    ContactInfo.class).getSingleResult();
            assertEquals("Home", contact.label);
        } finally {
            emf.runInTransaction(cleanup -> cleanup.createQuery("SELECT p FROM ProjectionOwner p", ProjectionOwner.class)
                    .getResultList().forEach(cleanup::remove));
        }
    }

    @Test
    public void testCriteriaProjectionWithCompositeSourceKey() {
        for (OwnerId id : List.of(new OwnerId(1, 1), new OwnerId(1, 2), new OwnerId(2, 1))) {
            CompositeOwner owner = new CompositeOwner();
            owner.id = id;
            owner.profile = new Profile();
            owner.profile.description = "Owner";
            owner.profile.aliases.add(id.region() + "-" + id.numberInRegion());
            em.persist(owner);
        }
        em.flush();
        em.clear();

        var cb = em.getCriteriaBuilder();
        var query = cb.createQuery(Profile.class);
        var owner = query.from(CompositeOwner.class);
        query.select(owner.get("profile")).orderBy(cb.asc(owner.get("id").get("region")),
                cb.asc(owner.get("id").get("numberInRegion")));
        List<Profile> profiles = em.createQuery(query).getResultList();
        assertEquals(List.of(Set.of("1-1"), Set.of("1-2"), Set.of("2-1")),
                profiles.stream().map(profile -> profile.aliases).toList());
    }
}
