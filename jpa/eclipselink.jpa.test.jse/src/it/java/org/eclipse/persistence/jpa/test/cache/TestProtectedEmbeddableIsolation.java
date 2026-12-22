/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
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
//     12/02/2026 - Jonathan S. Fisher
//       - 3092: Under PROTECTED isolation, a working copy shares its @Embedded instance with the shared cache original
package org.eclipse.persistence.jpa.test.cache;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.copying.PersistenceEntityCopyPolicy;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedEmbedChild;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedEmbedDetails;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedEmbedOwner;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedEmbedRecord;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedEmbedTransientOwner;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.SQLCallListener;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(EmfRunner.class)
public class TestProtectedEmbeddableIsolation {
    @Emf(createTables = DDLGen.DROP_CREATE, classes = {ProtectedEmbedOwner.class, ProtectedEmbedDetails.class,
            ProtectedEmbedRecord.class, ProtectedEmbedChild.class, ProtectedEmbedTransientOwner.class, ProtectedEmbedTransientOwner.Payload.class,
            ProtectedEmbedTransientOwner.OptionalNumber.class})
    private EntityManagerFactory emf;

    @SQLCallListener
    private List<String> sql;

    @Before
    public void warmSharedCache() {
        emf.runInTransaction(em -> {
            em.createStatement("DELETE FROM ProtectedEmbedTransientOwner").execute();
            em.createStatement("DELETE FROM ProtectedEmbedChild").execute();
            em.createStatement("DELETE FROM ProtectedEmbedOwner").execute();
            ProtectedEmbedDetails details = new ProtectedEmbedDetails();
            details.setValue("original");
            details.setNote("note");
            ProtectedEmbedOwner owner = new ProtectedEmbedOwner();
            owner.setId(1);
            owner.setDetails(details);
            ProtectedEmbedDetails extra = new ProtectedEmbedDetails();
            extra.setValue("nested");
            owner.setRecordValue(new ProtectedEmbedRecord(new byte[]{7}, new ArrayList<>(List.of(new ProtectedEmbedChild(1, "child"))), extra));
            em.persist(owner);
        });
        try (EntityManager em = emf.createEntityManager()) {
            readOwner(em);
        }
    }

    @Test
    public void uncommittedEditIsPrivateAndRollbackLeavesRowUnchanged() {
        ClassDescriptor descriptor = emf.unwrap(JpaEntityManagerFactory.class).getServerSession().getDescriptor(ProtectedEmbedOwner.class);
        Assert.assertTrue(descriptor.getCachePolicy().isProtectedIsolation());
        Assert.assertTrue("The owner must be woven", descriptor.getCopyPolicy() instanceof PersistenceEntityCopyPolicy);

        try (EntityManager writer = emf.createEntityManager(); EntityManager reader = emf.createEntityManager()) {
            writer.getTransaction().begin();
            try {
                ProtectedEmbedOwner first = readOwner(writer);
                ProtectedEmbedOwner second = readOwner(reader);
                first.getDetails().setValue("changed");
                Assert.assertEquals("original", second.getDetails().getValue());
            } finally {
                writer.getTransaction().rollback();
            }
        }
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("original", readOwner(em).getDetails().getValue());
        }
    }

    @Test
    public void commitWritesEditAfterAnotherEntityManagerReads() {
        emf.runInTransaction(writer -> {
            ProtectedEmbedOwner first = readOwner(writer);
            try (EntityManager reader = emf.createEntityManager()) {
                readOwner(reader);
                first.getDetails().setValue("changed");
            }
            sql.clear();
        });
        assertUpdate();
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("changed", readOwner(em).getDetails().getValue());
        }
    }

    @Test
    public void partialReadPreservesOmittedAttribute() {
        try (EntityManager em = emf.createEntityManager()) {
            ProtectedEmbedDetails details = readPartialOwner(em, "details.value").getDetails();
            Assert.assertEquals("original", details.getValue());
            Assert.assertEquals("note", details.getNote());
        }
    }

    @Test
    public void partialRefreshReadsSelectedColumnFromDatabase() throws SQLException {
        updateRowWithoutInvalidatingCache("UPDATE PROTECTEDEMBEDOWNER SET DETAIL_VALUE = 'updated' WHERE ID = 1");
        try (EntityManager em = emf.createEntityManager()) {
            ProtectedEmbedOwner refreshed = em.createQuery("SELECT o FROM ProtectedEmbedOwner o", ProtectedEmbedOwner.class)
                    .setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, "details.value")
                    .setHint(QueryHints.REFRESH, true).getSingleResult();
            Assert.assertEquals("updated", refreshed.getDetails().getValue());
        }
    }

    @Test
    public void partialReadAfterPartialCacheWarmupLoadsOmittedAttribute() {
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("original", readPartialOwner(em, "details.value").getDetails().getValue());
        }
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("note", readPartialOwner(em, "details.value").getDetails().getNote());
        }
    }

    @Test
    public void partialReadTracksChangesToOmittedAttribute() {
        emf.runInTransaction(writer -> {
            readPartialOwner(writer, "details.value").getDetails().setNote("changed");
            sql.clear();
        });
        assertUpdate();
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("changed", readOwner(em).getDetails().getNote());
        }
    }

    @Test
    public void partialReadRegistersOmittedRecordChild() {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            ProtectedEmbedOwner owner = readPartialOwner(em, "details.value");
            assertOmittedRecordChildManaged(em, owner);
            owner.getDetails().setNote("changed");
            sql.clear();
            em.getTransaction().commit();
        }
        assertUpdate();
        emf.getCache().evictAll();
        try (EntityManager reader = emf.createEntityManager()) {
            Assert.assertEquals("changed", readOwner(reader).getDetails().getNote());
        }
    }

    @Test
    public void partialRefreshTracksChangesToOmittedAttribute() {
        emf.runInTransaction(writer -> {
            writer.createQuery("SELECT o FROM ProtectedEmbedOwner o", ProtectedEmbedOwner.class)
                    .setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, "details.value")
                    .setHint(QueryHints.REFRESH, true).getSingleResult()
                    .getDetails().setNote("changed");
            sql.clear();
        });
        assertUpdate();
        Assert.assertFalse("Partial refresh must not re-insert the omitted record child. SQL: " + sql,
                sql.stream().anyMatch(call -> call.startsWith("INSERT") && call.contains("PROTECTEDEMBEDCHILD")));
        emf.getCache().evictAll();
        try (EntityManager reader = emf.createEntityManager()) {
            ProtectedEmbedOwner owner = readOwner(reader);
            Assert.assertEquals("changed", owner.getDetails().getNote());
            Assert.assertEquals("child", owner.getRecordValue().children().getFirst().getName());
        }
    }

    @Test
    public void partialReadIsolatesByteArray() {
        try (EntityManager writer = emf.createEntityManager(); EntityManager reader = emf.createEntityManager()) {
            writer.getTransaction().begin();
            try {
                byte[] writerData = readPartialOwner(writer, "details.value").getRecordValue().data();
                byte[] readerData = readPartialOwner(reader, "details.value").getRecordValue().data();
                Assert.assertEquals(7, readerData[0]);
                writerData[0] = 42;
                Assert.assertEquals("A partial read must not share the omitted record array", 7, readerData[0]);
            } finally {
                writer.getTransaction().rollback();
            }
        }
    }

    @Test
    public void partialReadIsolatesNestedEmbeddable() {
        try (EntityManager writer = emf.createEntityManager(); EntityManager reader = emf.createEntityManager()) {
            writer.getTransaction().begin();
            try {
                ProtectedEmbedDetails writerDetails = readPartialOwner(writer, "details.value").getRecordValue().extra();
                ProtectedEmbedDetails readerDetails = readPartialOwner(reader, "details.value").getRecordValue().extra();
                Assert.assertEquals("nested", readerDetails.getValue());
                writerDetails.setValue("changed");
                Assert.assertEquals("A partial read must not share the omitted record embeddable", "nested", readerDetails.getValue());
            } finally {
                writer.getTransaction().rollback();
            }
        }
    }

    @Test
    public void partialReadKeepsReadOnlyEmbeddablePrivate() {
        try (EntityManager first = emf.createEntityManager(); EntityManager second = emf.createEntityManager()) {
            first.unwrap(JpaEntityManager.class).getUnitOfWork().addReadOnlyClass(ProtectedEmbedDetails.class);
            second.unwrap(JpaEntityManager.class).getUnitOfWork().addReadOnlyClass(ProtectedEmbedDetails.class);
            Assert.assertNotSame(readPartialOwner(first, "details.value").getDetails(), readPartialOwner(second, "details.value").getDetails());
        }
    }

    @Test
    public void protectedOwnerPreservesRecordComponentsAndTracksReplacement() {
        emf.runInTransaction(writer -> {
            ProtectedEmbedOwner owner = readOwner(writer);
            ProtectedEmbedRecord original = owner.getRecordValue();
            Assert.assertArrayEquals(new byte[]{7}, original.data());
            Assert.assertEquals("child", original.children().getFirst().getName());
            try (EntityManager reader = emf.createEntityManager()) {
                ProtectedEmbedRecord other = readPartialOwner(reader, "recordValue").getRecordValue();
                owner.setRecordValue(new ProtectedEmbedRecord(new byte[]{9}, original.children(), original.extra()));
                Assert.assertArrayEquals(new byte[]{7}, other.data());
                Assert.assertEquals("child", other.children().getFirst().getName());
            }
        });
        emf.getCache().evictAll();
        try (EntityManager reader = emf.createEntityManager()) {
            Assert.assertArrayEquals(new byte[]{9}, readOwner(reader).getRecordValue().data());
        }
    }

    @Test
    public void recordComponentsBelongToTheirWorkingCopy() {
        try (EntityManager writer = emf.createEntityManager(); EntityManager reader = emf.createEntityManager()) {
            ProtectedEmbedRecord first = readOwner(writer).getRecordValue();
            ProtectedEmbedRecord second = readOwner(reader).getRecordValue();
            Assert.assertEquals("nested", first.extra().getValue());
            first.extra().setValue("changed");
            Assert.assertEquals("nested", second.extra().getValue());
            first.data()[0] = 42;
            Assert.assertArrayEquals("Uncommitted array mutation", new byte[]{7}, second.data());
            ProtectedEmbedChild firstChild = first.children().getFirst();
            Assert.assertTrue(writer.contains(firstChild));
            firstChild.setName("changed");
            Assert.assertEquals("child", second.children().getFirst().getName());
            first.children().clear();
            Assert.assertEquals(1, second.children().size());
        }
    }

    @Test
    public void warmRecordPreservesUnmappedConstructorComponents() throws SQLException {
        var payload = new ProtectedEmbedTransientOwner.Payload("persisted", "cached", 9, "transient", null, null, null);
        emf.runInTransaction(em -> em.persist(new ProtectedEmbedTransientOwner(1, payload)));
        updateRowWithoutInvalidatingCache("UPDATE PROTECTEDEMBEDTRANSIENTOWNER SET RECORD_NULLABLE = NULL WHERE ID = 1");
        try (EntityManager em = emf.createEntityManager()) {
            ProtectedEmbedTransientOwner owner = em.createQuery("SELECT o FROM ProtectedEmbedTransientOwner o",
                    ProtectedEmbedTransientOwner.class).getSingleResult();
            Assert.assertNull(owner.getPayload().number());
            Assert.assertNull(owner.getPayload().details());
            Assert.assertEquals("persisted", owner.getPayload().text());
            Assert.assertEquals(9, owner.getPayload().marker());
            Assert.assertEquals("transient", owner.getPayload().label());
            Assert.assertNull("A mapped SQL NULL replaces the cached value", owner.getPayload().nullableText());
        }
    }

    @Test
    public void warmRecordDistinguishesOmittedAndNullNestedEmbeddables() throws SQLException {
        ProtectedEmbedDetails details = new ProtectedEmbedDetails();
        details.setValue("present");
        var number = new ProtectedEmbedTransientOwner.OptionalNumber(42);
        var payload = new ProtectedEmbedTransientOwner.Payload("outer", null, 0, null, number, details, null);
        emf.runInTransaction(em -> em.persist(new ProtectedEmbedTransientOwner(1, payload)));
        try (EntityManager em = emf.createEntityManager()) {
            var warm = readPayload(em);
            Assert.assertEquals(number, warm.number());
            Assert.assertEquals("present", warm.details().getValue());
        }

        try (EntityManager em = emf.createEntityManager()) {
            // This partial native row supplies neither embedded component's columns.
            var partial = (ProtectedEmbedTransientOwner) em.createNativeQuery(
                    "SELECT ID, RECORD_TEXT, RECORD_NULLABLE FROM PROTECTEDEMBEDTRANSIENTOWNER",
                    ProtectedEmbedTransientOwner.class).getSingleResult();
            Assert.assertEquals(number, partial.getPayload().number());
            Assert.assertEquals("present", partial.getPayload().details().getValue());
        }

        updateRowWithoutInvalidatingCache("UPDATE PROTECTEDEMBEDTRANSIENTOWNER "
                + "SET OPTIONAL_NUMBER = NULL, DETAIL_VALUE = NULL, DETAIL_NOTE = NULL WHERE ID = 1");
        try (EntityManager em = emf.createEntityManager()) {
            var refreshed = readPayload(em);
            Assert.assertEquals("outer", refreshed.text());
            Assert.assertNull(refreshed.number());
            Assert.assertNull(refreshed.details());
        }
    }

    @Test
    public void warmRecordRegistersEagerRelationshipWithSmartMerge() {
        emf.runInTransaction(em -> {
            ProtectedEmbedChild child = em.find(ProtectedEmbedChild.class, 1);
            var payload = new ProtectedEmbedTransientOwner.Payload("outer", null, 0, null, null, null, child);
            em.persist(new ProtectedEmbedTransientOwner(1, payload));
        });
        boolean previous = UnitOfWorkImpl.isSmartMerge();
        try (EntityManager em = emf.createEntityManager()) {
            UnitOfWorkImpl.setSmartMerge(true);
            ProtectedEmbedChild child = readPayload(em).related();
            Assert.assertNotNull(child);
            Assert.assertTrue(em.contains(child));
            Assert.assertSame(child, em.find(ProtectedEmbedChild.class, 1));
        } finally {
            UnitOfWorkImpl.setSmartMerge(previous);
        }
    }

    private ProtectedEmbedTransientOwner.Payload readPayload(EntityManager em) {
        return em.createQuery("SELECT o FROM ProtectedEmbedTransientOwner o", ProtectedEmbedTransientOwner.class)
                .getSingleResult().getPayload();
    }

    private void updateRowWithoutInvalidatingCache(String sqlUpdate) throws SQLException {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try (Statement statement = em.unwrap(Connection.class).createStatement()) {
                Assert.assertEquals(1, statement.executeUpdate(sqlUpdate));
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private void assertUpdate() {
        Assert.assertTrue("Commit should issue an UPDATE. SQL: " + sql, sql.stream().anyMatch(call -> call.startsWith("UPDATE")));
    }

    private ProtectedEmbedOwner readOwner(EntityManager em) {
        sql.clear();
        ProtectedEmbedOwner owner = em.createQuery("SELECT o FROM ProtectedEmbedOwner o", ProtectedEmbedOwner.class).getSingleResult();
        Assert.assertFalse("JPQL must read the database", sql.isEmpty());
        return owner;
    }

    private ProtectedEmbedOwner readPartialOwner(EntityManager em, String attribute) {
        sql.clear();
        ProtectedEmbedOwner owner = em.createQuery("SELECT o FROM ProtectedEmbedOwner o", ProtectedEmbedOwner.class)
                .setHint(QueryHints.FETCH_GROUP_ATTRIBUTE, attribute)
                .getSingleResult();
        Assert.assertFalse("Partial JPQL must read the database", sql.isEmpty());
        return owner;
    }

    private void assertOmittedRecordChildManaged(EntityManager em, ProtectedEmbedOwner owner) {
        // Read the omitted mapping directly so a fetch-group getter cannot hide an unregistered child.
        ProtectedEmbedRecord record = (ProtectedEmbedRecord) em.unwrap(JpaEntityManager.class).getUnitOfWork()
                .getDescriptor(owner).getObjectBuilder().getMappingForAttributeName("recordValue")
                .getAttributeValueFromObject(owner);
        ProtectedEmbedChild child = record.children().getFirst();
        Assert.assertTrue("Omitted record child must be managed after a partial protected read", em.contains(child));
        Assert.assertSame(child, em.find(ProtectedEmbedChild.class, 1));
    }
}
