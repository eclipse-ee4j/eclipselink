/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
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
//     02/21/2022 - AlphaBeth
//       - 1439: Original reproducer, https://github.com/eclipse-ee4j/eclipselink/issues/1439
//     12/02/2026 - Jonathan S. Fisher
//       - 1439: Entity that failed attribute conversion is left in the shared cache
package org.eclipse.persistence.jpa.converter;

import java.util.Collections;
import java.util.Map;

import javax.persistence.CacheRetrieveMode;
import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.PersistenceException;

import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.converter.converters.FailingConverter;
import org.eclipse.persistence.jpa.converter.model.failing.ConvertEntityFailing;
import org.eclipse.persistence.jpa.converter.model.failing.ConvertEntityFailingProtected;
import org.eclipse.persistence.jpa.converter.model.failing.VersionedConverterEntity;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(EmfRunner.class)
public class TestFailingConverter {
    @Emf(name = "failing-converter", createTables = DDLGen.DROP_CREATE,
         classes = { ConvertEntityFailing.class, VersionedConverterEntity.class, FailingConverter.class })
    private EntityManagerFactory emf;

    @Emf(name = "failing-converter-protected", createTables = DDLGen.DROP_CREATE,
         classes = { ConvertEntityFailingProtected.class, FailingConverter.class })
    private EntityManagerFactory emfProtected;

    private static final Map<String, Object> SOME_PROPERTY = Collections.<String, Object>singletonMap(QueryHints.FETCH_GROUP_ATTRIBUTE, "someProperty");
    private static final Map<String, Object> FAILING_PROPERTY = Collections.<String, Object>singletonMap(QueryHints.FETCH_GROUP_ATTRIBUTE, "failingProperty");

    @Test
    public void testFailedBuildIsNotCached() {
        executeUpdate(emf, "INSERT INTO CONVERTENTITYFAILING (ID, SOMEPROPERTY, FAILINGPROPERTY) VALUES (1, 'some value', 'fail')");

        assertFindFails(1L, Collections.<String, Object>emptyMap());
        assertFindFails(1L, Collections.<String, Object>emptyMap());
    }

    @Test
    public void testFailedRefreshIsNotCached() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.persist(new ConvertEntityFailing(2, "some value", FailingConverter.FAIL));
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
        emf.getCache().evict(ConvertEntityFailing.class, 2L);

        assertFindFails(2L, Collections.<String, Object>emptyMap());
        assertFindFails(2L, Collections.<String, Object>emptyMap());
    }

    @Test
    public void testFailedBypassReadDoesNotLeaveMixedVersions() {
        cacheVersionOneThenWriteInvalidVersionTwo(5L);
        assertFindFails(VersionedConverterEntity.class, 5L, Collections.<String, Object>singletonMap(QueryHints.CACHE_RETRIEVE_MODE, CacheRetrieveMode.BYPASS));

        executeUpdate(emf, "UPDATE VERSIONEDCONVERTERENTITY SET FAILINGPROPERTY = 'repaired' WHERE ID = 5");
        EntityManager em = emf.createEntityManager();
        try {
            VersionedConverterEntity entity = em.find(VersionedConverterEntity.class, 5L);
            Assert.assertEquals(2L, entity.getChangeNumber());
            Assert.assertEquals("repaired", entity.getFailingProperty());
        } finally {
            em.close();
        }
    }

    @Test
    public void testFailedVersionedRefreshRetriesAtSameVersion() {
        cacheVersionOneThenWriteInvalidVersionTwo(6L);
        emf.getCache().evict(VersionedConverterEntity.class, 6L);

        assertFindFails(VersionedConverterEntity.class, 6L, Collections.<String, Object>emptyMap());
        assertFindFails(VersionedConverterEntity.class, 6L, Collections.<String, Object>emptyMap());
    }

    @Test
    public void testFailedVersionedFetchGroupUnionRetriesFullRead() {
        cacheVersionWithoutFailingProperty(7L);

        assertFindFails(VersionedConverterEntity.class, 7L, Collections.<String, Object>emptyMap());
        assertFindFails(VersionedConverterEntity.class, 7L, Collections.<String, Object>emptyMap());
    }

    @Test
    public void testFailedVersionedFetchGroupRefreshRetriesFullRead() {
        cacheVersionWithoutFailingProperty(8L);
        emf.getCache().evict(VersionedConverterEntity.class, 8L);

        assertFindFails(VersionedConverterEntity.class, 8L, Collections.<String, Object>emptyMap());
        assertFindFails(VersionedConverterEntity.class, 8L, Collections.<String, Object>emptyMap());
    }

    private void cacheVersionWithoutFailingProperty(long id) {
        executeUpdate(emf, "INSERT INTO VERSIONEDCONVERTERENTITY (ID, CHANGENUMBER, FAILINGPROPERTY) VALUES (" + id + ", 1, 'fail')");
        EntityManager em = emf.createEntityManager();
        try {
            Map<String, Object> versionOnly = Collections.<String, Object>singletonMap(QueryHints.FETCH_GROUP_ATTRIBUTE, "changeNumber");
            Assert.assertEquals(1L, em.find(VersionedConverterEntity.class, id, versionOnly).getChangeNumber());
        } finally {
            em.close();
        }
    }

    private void cacheVersionOneThenWriteInvalidVersionTwo(long id) {
        executeUpdate(emf, "INSERT INTO VERSIONEDCONVERTERENTITY (ID, CHANGENUMBER, FAILINGPROPERTY) VALUES (" + id + ", 1, 'original')");
        EntityManager em = emf.createEntityManager();
        try {
            VersionedConverterEntity entity = em.find(VersionedConverterEntity.class, id);
            Assert.assertEquals(1L, entity.getChangeNumber());
            Assert.assertEquals("original", entity.getFailingProperty());
        } finally {
            em.close();
        }
        executeUpdate(emf, "UPDATE VERSIONEDCONVERTERENTITY SET CHANGENUMBER = 2, FAILINGPROPERTY = 'fail' WHERE ID = " + id);
    }

    @Test
    public void testFailedFetchGroupRefreshIsNotCached() {
        executeUpdate(emf, "INSERT INTO CONVERTENTITYFAILING (ID, SOMEPROPERTY, FAILINGPROPERTY) VALUES (3, 'some value', 'fail')");

        // Cache a partial object without the failing attribute, then refresh it with the failing attribute.
        EntityManager em = emf.createEntityManager();
        try {
            Assert.assertEquals("some value", em.find(ConvertEntityFailing.class, 3L, SOME_PROPERTY).getSomeProperty());
        } finally {
            em.close();
        }
        emf.getCache().evict(ConvertEntityFailing.class, 3L);
        assertFindFails(3L, FAILING_PROPERTY);

        executeUpdate(emf, "UPDATE CONVERTENTITYFAILING SET FAILINGPROPERTY = 'repaired' WHERE ID = 3");
        em = emf.createEntityManager();
        try {
            Assert.assertEquals("repaired", em.find(ConvertEntityFailing.class, 3L, FAILING_PROPERTY).getFailingProperty());
        } finally {
            em.close();
        }
    }

    @Test
    public void testFailedFetchGroupUnionIsNotCached() {
        executeUpdate(emf, "INSERT INTO CONVERTENTITYFAILING (ID, SOMEPROPERTY, FAILINGPROPERTY) VALUES (4, 'some value', 'fail')");

        // Cache a partial object without the failing attribute, then extend it with the failing attribute.
        EntityManager em = emf.createEntityManager();
        try {
            Assert.assertEquals("some value", em.find(ConvertEntityFailing.class, 4L, SOME_PROPERTY).getSomeProperty());
        } finally {
            em.close();
        }
        assertFindFails(4L, FAILING_PROPERTY);

        executeUpdate(emf, "UPDATE CONVERTENTITYFAILING SET FAILINGPROPERTY = 'repaired' WHERE ID = 4");
        em = emf.createEntityManager();
        try {
            Assert.assertEquals("repaired", em.find(ConvertEntityFailing.class, 4L, FAILING_PROPERTY).getFailingProperty());
        } finally {
            em.close();
        }
    }

    @Test
    public void testFailedUnitOfWorkCloneIsNotCached() {
        executeUpdate(emfProtected, "INSERT INTO CONVERTENTITYFAILINGPROTECTED (ID, SOMEPROPERTY, FAILINGPROPERTY) VALUES (2, 'some value', 'fail')");

        // Protected objects are built directly into the unit of work of the EntityManager.
        EntityManager em = emfProtected.createEntityManager();
        try {
            assertFindFails(em, ConvertEntityFailingProtected.class, 2L, Collections.<String, Object>emptyMap());
            assertFindFails(em, ConvertEntityFailingProtected.class, 2L, Collections.<String, Object>emptyMap());
        } finally {
            em.close();
        }
    }

    @Test
    public void testFailedProtectedBuildIsNotCached() {
        executeUpdate(emfProtected, "INSERT INTO CONVERTENTITYFAILINGPROTECTED (ID, SOMEPROPERTY, FAILINGPROPERTY) VALUES (1, 'some value', 'fail')");
        // Read-only queries build protected objects in the isolated client session of the EntityManager.
        Map<String, Object> readOnly = Collections.<String, Object>singletonMap(QueryHints.READ_ONLY, HintValues.TRUE);

        EntityManager em = emfProtected.createEntityManager();
        try {
            assertFindFails(em, ConvertEntityFailingProtected.class, 1L, readOnly);

            executeUpdate(emfProtected, "UPDATE CONVERTENTITYFAILINGPROTECTED SET FAILINGPROPERTY = 'repaired' WHERE ID = 1");
            ConvertEntityFailingProtected entity = em.find(ConvertEntityFailingProtected.class, 1L, readOnly);
            Assert.assertEquals("some value", entity.getSomeProperty());
            Assert.assertEquals("repaired", entity.getFailingProperty());
        } finally {
            em.close();
        }
    }

    private void executeUpdate(EntityManagerFactory factory, String sql) {
        EntityManager em = factory.createEntityManager();
        try {
            em.getTransaction().begin();
            Assert.assertEquals(1, em.createNativeQuery(sql).executeUpdate());
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private void assertFindFails(long id, Map<String, Object> properties) {
        assertFindFails(ConvertEntityFailing.class, id, properties);
    }

    private void assertFindFails(Class<?> entityClass, long id, Map<String, Object> properties) {
        EntityManager em = emf.createEntityManager();
        try {
            assertFindFails(em, entityClass, id, properties);
        } finally {
            em.close();
        }
    }

    private void assertFindFails(EntityManager em, Class<?> entityClass, long id, Map<String, Object> properties) {
        try {
            em.find(entityClass, id, properties);
            Assert.fail("No PersistenceException was thrown.");
        } catch (PersistenceException pe) {
            Assert.assertTrue("Expected FailingConverter.ConversionFailure as the cause of " + pe,
                    pe.getCause() instanceof FailingConverter.ConversionFailure);
        }
    }
}
