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

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.cache.model.IsolatedDepartment;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedBulkOwner;
import org.eclipse.persistence.jpa.test.cache.model.ProtectedRelatedItem;
import org.eclipse.persistence.jpa.test.cache.model.SharedBulkOwner;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.PUPropertiesProvider;
import org.eclipse.persistence.sessions.IdentityMapAccessor;
import org.eclipse.persistence.sessions.UnitOfWork;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(EmfRunner.class)
public class TestProtectedBulkUpdate implements PUPropertiesProvider {
    @Emf(createTables = DDLGen.DROP_CREATE, classes = {ProtectedBulkOwner.class, SharedBulkOwner.class})
    private EntityManagerFactory emf;

    @Emf(name = "protected-bulk-relationship", createTables = DDLGen.DROP_CREATE,
            classes = {IsolatedDepartment.class, ProtectedRelatedItem.class})
    private EntityManagerFactory relationshipEmf;

    @Before
    public void warmSharedCache() {
        emf.runInTransaction(em -> {
            em.createQuery("DELETE FROM ProtectedBulkOwner").executeUpdate();
            em.createQuery("DELETE FROM SharedBulkOwner").executeUpdate();
            for (long id = 1L; id <= 2L; id++) {
                ProtectedBulkOwner owner = new ProtectedBulkOwner();
                owner.setId(id);
                owner.setName("before");
                em.persist(owner);
                SharedBulkOwner shared = new SharedBulkOwner();
                shared.setId(id);
                shared.setName("before");
                em.persist(shared);
            }
        });
        emf.getCache().evictAll();
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("before", em.find(ProtectedBulkOwner.class, 1L).getName());
            Assert.assertEquals("before", em.find(SharedBulkOwner.class, 1L).getName());
        }
    }

    @Test
    public void committedUpdateIsVisibleToTheNextEntityManager() {
        emf.runInTransaction(em -> {
            int updated = em.createQuery("UPDATE ProtectedBulkOwner p SET p.name = 'after' WHERE p.id = 1")
                    .executeUpdate();
            Assert.assertEquals(1, updated);
        });
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("after", em.find(ProtectedBulkOwner.class, 1L).getName());
        }
    }

    @Test
    public void reusedProtectedWriterLeavesTheRefilledRowValid() {
        reusedWriterLeavesTheRefilledRowValid(ProtectedBulkOwner.class);
    }

    @Test
    public void reusedSharedWriterLeavesTheRefilledRowValid() {
        reusedWriterLeavesTheRefilledRowValid(SharedBulkOwner.class);
    }

    @Test
    public void byOwnerIdLeavesTheOtherRowCached() {
        checkOwnerIdPredicate("i.id");
    }

    @Test
    public void byOwnerIdColumnLeavesTheOtherRowCached() {
        checkOwnerIdPredicate("COLUMN('ID', i)");
    }

    private void checkOwnerIdPredicate(String idExpression) {
        seedRelatedItems();
        relationshipEmf.getCache().evictAll();
        try (EntityManager em = relationshipEmf.createEntityManager()) {
            Assert.assertEquals("before", em.find(ProtectedRelatedItem.class, 1L).getLabel());
            Assert.assertEquals("before", em.find(ProtectedRelatedItem.class, 2L).getLabel());
        }
        relationshipEmf.runInTransaction(em -> {
            int updated = em.createQuery("UPDATE ProtectedRelatedItem i SET i.label = 'after' WHERE " + idExpression + " = :id")
                    .setParameter("id", 1L)
                    .executeUpdate();
            Assert.assertEquals(1, updated);
        });
        String cached;
        try (EntityManager em = relationshipEmf.createEntityManager()) {
            cached = em.find(ProtectedRelatedItem.class, 1L).getLabel();
        }
        IdentityMapAccessor cache = relationshipEmf.unwrap(JpaEntityManagerFactory.class)
                .getServerSession().getIdentityMapAccessor();
        Assert.assertTrue("An id predicate invalidated the untouched second row",
                cache.isValid(2L, ProtectedRelatedItem.class));
        try (EntityManager em = relationshipEmf.createEntityManager()) {
            Assert.assertEquals("before", em.find(ProtectedRelatedItem.class, 2L).getLabel());
        }
        Assert.assertEquals("Before explicit eviction", "after", cached);
    }

    @Test
    public void byDepartmentId() {
        updateThroughDepartment("i.department.id = :value", false);
    }

    @Test
    public void byDepartment() {
        updateThroughDepartment("i.department = :value", true);
    }

    @Test
    public void directQueryKeyAliasForForeignKeyDoesNotServeTheOldRow() {
        seedRelatedItems();
        relationshipEmf.getCache().evictAll();
        try (EntityManager em = relationshipEmf.createEntityManager()) {
            Assert.assertEquals("before", em.find(ProtectedRelatedItem.class, 1L).getLabel());
            Assert.assertEquals("before", em.find(ProtectedRelatedItem.class, 2L).getLabel());
        }
        relationshipEmf.runInTransaction(em -> {
            int updated = em.createQuery(
                    "UPDATE ProtectedRelatedItem i SET i.label = 'after' WHERE i.deptFk = :id")
                    .setParameter("id", 1L)
                    .executeUpdate();
            Assert.assertEquals(1, updated);
        });
        assertAffectedOwnerIsAfterAndOtherOwnerStaysValid();
    }

    @Test
    public void relationshipInsideInListDoesNotServeTheOldRow() {
        seedRelatedItems();
        relationshipEmf.getCache().evictAll();
        IsolatedDepartment department;
        try (EntityManager em = relationshipEmf.createEntityManager()) {
            Assert.assertEquals("before", em.find(ProtectedRelatedItem.class, 1L).getLabel());
            Assert.assertEquals("before", em.find(ProtectedRelatedItem.class, 2L).getLabel());
            department = em.find(IsolatedDepartment.class, 1L);
        }
        IsolatedDepartment inList = department;
        relationshipEmf.runInTransaction(em -> {
            IsolatedDepartment managed = em.find(IsolatedDepartment.class, inList.getId());
            int updated = em.createQuery(
                    "UPDATE ProtectedRelatedItem i SET i.label = 'after' WHERE i.department IN :depts")
                    .setParameter("depts", List.of(managed))
                    .executeUpdate();
            Assert.assertEquals(1, updated);
        });
        assertAffectedOwnerIsAfterAndOtherOwnerStaysValid();
    }

    private void assertAffectedOwnerIsAfterAndOtherOwnerStaysValid() {
        String cached;
        try (EntityManager em = relationshipEmf.createEntityManager()) {
            cached = em.find(ProtectedRelatedItem.class, 1L).getLabel();
        }
        IdentityMapAccessor cache = relationshipEmf.unwrap(JpaEntityManagerFactory.class)
                .getServerSession().getIdentityMapAccessor();
        Assert.assertTrue("The IN or query-key update invalidated the untouched second row",
                cache.isValid(2L, ProtectedRelatedItem.class));
        try (EntityManager em = relationshipEmf.createEntityManager()) {
            Assert.assertEquals("before", em.find(ProtectedRelatedItem.class, 2L).getLabel());
        }
        Assert.assertEquals("Before explicit eviction", "after", cached);
    }

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        if (!"protected-bulk-relationship".equals(puName)) {
            return null;
        }
        Map<String, Object> properties = new HashMap<>();
        properties.put(PersistenceUnitProperties.DESCRIPTOR_CUSTOMIZER_ + ProtectedRelatedItem.class.getName(),
                ProtectedRelatedItemDeptFkCustomizer.class.getName());
        return properties;
    }

    private void seedRelatedItems() {
        relationshipEmf.runInTransaction(em -> {
            em.createQuery("DELETE FROM ProtectedRelatedItem").executeUpdate();
            em.createQuery("DELETE FROM IsolatedDepartment").executeUpdate();
            for (long id = 1L; id <= 2L; id++) {
                IsolatedDepartment department = new IsolatedDepartment();
                department.setId(id);
                em.persist(department);
                ProtectedRelatedItem item = new ProtectedRelatedItem();
                item.setId(id);
                item.setLabel("before");
                item.setDepartment(department);
                em.persist(item);
            }
        });
    }

    /**
     * The protected item is already "after" in the cache when executeUpdate returns,
     * and the database row is "after" as well. Evicting first would hide a stale cache.
     */
    private void updateThroughDepartment(String predicate, boolean useEntity) {
        seedRelatedItems();
        relationshipEmf.getCache().evictAll();
        try (EntityManager em = relationshipEmf.createEntityManager()) {
            Assert.assertEquals("before", em.find(ProtectedRelatedItem.class, 1L).getLabel());
        }
        relationshipEmf.runInTransaction(em -> {
            Object value = useEntity ? em.find(IsolatedDepartment.class, 1L) : Long.valueOf(1L);
            int updated = em.createQuery("UPDATE ProtectedRelatedItem i SET i.label = 'after' WHERE " + predicate)
                    .setParameter("value", value)
                    .executeUpdate();
            Assert.assertEquals(1, updated);
        });
        String cached;
        try (EntityManager em = relationshipEmf.createEntityManager()) {
            cached = em.find(ProtectedRelatedItem.class, 1L).getLabel();
        }
        relationshipEmf.getCache().evict(ProtectedRelatedItem.class, 1L);
        try (EntityManager em = relationshipEmf.createEntityManager()) {
            Assert.assertEquals("After explicit eviction", "after", em.find(ProtectedRelatedItem.class, 1L).getLabel());
            relationshipEmf.getCache().evict(ProtectedRelatedItem.class, 2L);
        }
        try (EntityManager em = relationshipEmf.createEntityManager()) {
            Assert.assertEquals("before", em.find(ProtectedRelatedItem.class, 2L).getLabel());
        }
        Assert.assertEquals("Before explicit eviction", "after", cached);
    }

    @Test
    public void laterBulkUpdateStillReplacesTheCachedValue() {
        reusedWriterLeavesTheRefilledRowValid(ProtectedBulkOwner.class);
        emf.runInTransaction(em -> {
            int updated = em.createQuery("UPDATE ProtectedBulkOwner p SET p.name = 'later' WHERE p.id = 1")
                    .executeUpdate();
            Assert.assertEquals(1, updated);
        });
        try (EntityManager em = emf.createEntityManager()) {
            Assert.assertEquals("later", em.find(ProtectedBulkOwner.class, 1L).getName());
        }
    }

    private void reusedWriterLeavesTheRefilledRowValid(Class<?> type) {
        IdentityMapAccessor cache = emf.unwrap(JpaEntityManagerFactory.class).getServerSession().getIdentityMapAccessor();
        try (EntityManager writer = emf.createEntityManager()) {
            writer.getTransaction().begin();
            try {
                int updated = writer.createQuery("UPDATE " + type.getSimpleName() + " e SET e.name = 'after' WHERE e.id = 1")
                        .executeUpdate();
                Assert.assertEquals(1, updated);
                Assert.assertFalse(completedQueries(writer).isEmpty());
                writer.flush();
                Assert.assertFalse("A flush dropped the bulk query before commit", completedQueries(writer).isEmpty());
                writer.getTransaction().commit();
            } catch (RuntimeException | AssertionError failure) {
                if (writer.getTransaction().isActive()) {
                    writer.getTransaction().rollback();
                }
                throw failure;
            }
            Assert.assertTrue(completedQueries(writer).isEmpty());

            emf.getCache().evict(type, 1L);
            try (EntityManager reader = emf.createEntityManager()) {
                Assert.assertEquals("after", name(reader.find(type, 1L)));
            }
            Assert.assertTrue(cache.isValid(1L, type));

            writer.getTransaction().begin();
            name(writer.find(type, 2L), "again");
            writer.getTransaction().commit();
            try (EntityManager reader = emf.createEntityManager()) {
                Assert.assertEquals("after", name(reader.find(type, 1L)));
            }
            Assert.assertTrue("The second commit invalidated the untouched first row", cache.isValid(1L, type));
        }
    }

    private static List<?> completedQueries(EntityManager entityManager) {
        try {
            UnitOfWork unitOfWork = entityManager.unwrap(UnitOfWork.class);
            Field field = UnitOfWorkImpl.class.getDeclaredField("modifyAllQueries");
            field.setAccessible(true);
            List<?> queries = (List<?>) field.get(unitOfWork);
            return queries == null ? List.of() : queries;
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static String name(Object entity) {
        if (entity instanceof ProtectedBulkOwner owner) {
            return owner.getName();
        }
        return ((SharedBulkOwner) entity).getName();
    }

    private static void name(Object entity, String name) {
        if (entity instanceof ProtectedBulkOwner owner) {
            owner.setName(name);
        } else {
            ((SharedBulkOwner) entity).setName(name);
        }
    }
}
