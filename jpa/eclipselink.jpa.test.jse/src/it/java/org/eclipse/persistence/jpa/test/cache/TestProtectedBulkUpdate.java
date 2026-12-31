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

import java.io.Serializable;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Query;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.Cache;
import org.eclipse.persistence.annotations.CacheIsolationType;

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

    @Emf(name = "review-owner", createTables = DDLGen.DROP_CREATE,
            classes = {ProtectedRelatedItem.class, IsolatedDepartment.class, SharedBulkOwner.class})
    private EntityManagerFactory reviewEmf;

    @Emf(name = "review-other", createTables = DDLGen.DROP_CREATE,
            classes = {Owner.class, Department.class, NaturalDepartment.class, AmountDepartment.class,
                    ExtraDepartment.class, Detail.class, SharedTarget.class})
    private EntityManagerFactory reviewOther;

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

    private void seedReview() {
        reviewEmf.runInTransaction(em -> {
            em.createQuery("DELETE FROM ProtectedRelatedItem").executeUpdate();
            em.createQuery("DELETE FROM IsolatedDepartment").executeUpdate();
            em.createQuery("DELETE FROM SharedBulkOwner").executeUpdate();
            for (long id = 1; id <= 2; id++) {
                IsolatedDepartment department = new IsolatedDepartment();
                department.setId(10L + id);
                em.persist(department);
                ProtectedRelatedItem item = new ProtectedRelatedItem();
                item.setId(id);
                item.setLabel("before");
                item.setDepartment(department);
                em.persist(item);
                SharedBulkOwner shared = new SharedBulkOwner();
                shared.setId(id);
                shared.setName("before");
                em.persist(shared);
            }
            SharedBulkOwner third = new SharedBulkOwner();
            third.setId(3L);
            third.setName("before");
            em.persist(third);
        });
        reviewEmf.getCache().evictAll();
        try (EntityManager em = reviewEmf.createEntityManager()) {
            for (long id = 1; id <= 2; id++) {
                Assert.assertEquals("before", em.find(ProtectedRelatedItem.class, id).getLabel());
                Assert.assertEquals("before", em.find(SharedBulkOwner.class, id).getName());
            }
        }
    }

    private static String readReview(EntityManagerFactory factory, Class<?> type, long id) {
        try (EntityManager em = factory.createEntityManager()) {
            Object item = em.find(type, id);
            if (item == null) {
                return null;
            }
            if (item instanceof ProtectedRelatedItem related) {
                return related.getLabel();
            }
            if (item instanceof SharedBulkOwner shared) {
                return shared.getName();
            }
            return ((Owner) item).label;
        }
    }

    private static void checkReview(EntityManagerFactory factory, Class<?> type, String expected) {
        // Capture both cached values before evicting. Check the database first,
        // so a SQL or fixture failure cannot look like a stale read.
        String cached = readReview(factory, type, 1L);
        String second = readReview(factory, type, 2L);
        factory.getCache().evictAll();
        Assert.assertEquals("database row", expected, readReview(factory, type, 1L));
        Assert.assertEquals("database sibling", "before", readReview(factory, type, 2L));
        Assert.assertEquals("cached sibling", "before", second);
        Assert.assertEquals("fresh EM before eviction", expected, cached);
    }

    private void updateReview(String predicate, Object value) {
        seedReview();
        reviewEmf.runInTransaction(em -> {
            Query query = em.createQuery(
                    "UPDATE ProtectedRelatedItem i SET i.label = 'after' WHERE " + predicate);
            if (value != null) {
                query.setParameter("v", value);
            }
            Assert.assertEquals(1, query.executeUpdate());
        });
        checkReview(reviewEmf, ProtectedRelatedItem.class, "after");
    }

    @Test
    public void columnFk() {
        updateReview("COLUMN('DEPARTMENT_ID', i) = :v", 11L);
    }

    @Test
    public void columnFkLiteral() {
        updateReview("COLUMN('DEPARTMENT_ID', i) = 11", null);
    }

    @Test
    public void departmentId() {
        updateReview("i.department.id = :v", 11L);
    }

    @Test
    public void departmentIdIn() {
        updateReview("i.department.id IN :v", List.of(11L));
    }

    @Test
    public void departmentIdInLiteral() {
        updateReview("i.department.id IN (11, 42)", null);
    }

    @Test
    public void departmentIdRange() {
        updateReview("i.department.id < :v", 12L);
    }

    @Test
    public void ownerOnly() {
        updateReview("i.id = :v", 1L);
    }

    @Test
    public void columnFkDelete() {
        seedReview();
        reviewEmf.runInTransaction(em -> Assert.assertEquals(1,
                em.createQuery("DELETE FROM ProtectedRelatedItem i WHERE COLUMN('DEPARTMENT_ID', i) = :v")
                        .setParameter("v", 11L)
                        .executeUpdate()));
        checkReview(reviewEmf, ProtectedRelatedItem.class, null);
    }

    @Test
    public void sharedCriteriaIn() {
        seedReview();
        SharedBulkOwner owner;
        try (EntityManager em = reviewEmf.createEntityManager()) {
            owner = em.find(SharedBulkOwner.class, 1L);
        }
        reviewEmf.runInTransaction(em -> {
            var update = em.getCriteriaBuilder().createCriteriaUpdate(SharedBulkOwner.class);
            var root = update.from(SharedBulkOwner.class);
            update.set("name", "after").where(root.in(List.of(owner)));
            Assert.assertEquals(1, em.createQuery(update).executeUpdate());
        });
        checkReview(reviewEmf, SharedBulkOwner.class, "after");
    }

    @Test
    public void namedRelationshipParameters() {
        seedReview();
        reviewEmf.runInTransaction(em -> {
            IsolatedDepartment department = em.find(IsolatedDepartment.class, 11L);
            Assert.assertEquals(1, em.createQuery(
                    "UPDATE ProtectedRelatedItem i SET i.label='after' WHERE i.department IN (:a, :b)")
                    .setParameter("a", department)
                    .setParameter("b", department)
                    .executeUpdate());
        });
        checkReview(reviewEmf, ProtectedRelatedItem.class, "after");
    }

    @Test
    public void byCriteriaEntity() {
        seedReview();
        reviewEmf.runInTransaction(em -> {
            var update = em.getCriteriaBuilder().createCriteriaUpdate(ProtectedRelatedItem.class);
            var root = update.from(ProtectedRelatedItem.class);
            update.set("label", "after").where(root.get("department").in(List.of(em.find(IsolatedDepartment.class, 11L))));
            Assert.assertEquals(1, em.createQuery(update).executeUpdate());
        });
        checkReview(reviewEmf, ProtectedRelatedItem.class, "after");
    }

    @Test
    public void nullDepartment() {
        seedReview();
        reviewEmf.runInTransaction(em -> em.find(ProtectedRelatedItem.class, 1L).setDepartment(null));
        reviewEmf.getCache().evictAll();
        Assert.assertEquals("before", readReview(reviewEmf, ProtectedRelatedItem.class, 1L));
        Assert.assertEquals("before", readReview(reviewEmf, ProtectedRelatedItem.class, 2L));
        reviewEmf.runInTransaction(em -> Assert.assertEquals(1, em.createQuery(
                "UPDATE ProtectedRelatedItem i SET i.label='after' WHERE i.department IS NULL").executeUpdate()));
        checkReview(reviewEmf, ProtectedRelatedItem.class, "after");
    }

    @Test
    public void sharedCriteriaDeleteIn() {
        seedReview();
        SharedBulkOwner owner;
        try (EntityManager em = reviewEmf.createEntityManager()) {
            owner = em.find(SharedBulkOwner.class, 1L);
        }
        reviewEmf.runInTransaction(em -> {
            var delete = em.getCriteriaBuilder().createCriteriaDelete(SharedBulkOwner.class);
            var root = delete.from(SharedBulkOwner.class);
            delete.where(root.in(List.of(owner)));
            Assert.assertEquals(1, em.createQuery(delete).executeUpdate());
        });
        checkReview(reviewEmf, SharedBulkOwner.class, null);
    }

    @Test
    public void sharedTwoParameters() {
        seedReview();
        reviewEmf.runInTransaction(em -> {
            SharedBulkOwner one = em.find(SharedBulkOwner.class, 1L);
            SharedBulkOwner third = em.find(SharedBulkOwner.class, 3L);
            Assert.assertEquals(2, em.createQuery(
                    "UPDATE SharedBulkOwner s SET s.name='after' WHERE s IN (:a, :b)")
                    .setParameter("a", one)
                    .setParameter("b", third)
                    .executeUpdate());
        });
        checkReview(reviewEmf, SharedBulkOwner.class, "after");
    }

    @Test
    public void sharedRelationshipTwoParameters() {
        seedReviewOther();
        reviewOther.runInTransaction(em -> {
            SharedTarget first = em.find(SharedTarget.class, 11L);
            SharedTarget third = em.find(SharedTarget.class, 13L);
            Assert.assertEquals(1, em.createQuery(
                    "UPDATE ReviewOwner o SET o.label='after' WHERE o.shared IN (:a, :b)")
                    .setParameter("a", first)
                    .setParameter("b", third)
                    .executeUpdate());
        });
        checkReview(reviewOther, Owner.class, "after");
    }

    @Test
    public void sharedRelationshipCriteria() {
        seedReviewOther();
        reviewOther.runInTransaction(em -> {
            var update = em.getCriteriaBuilder().createCriteriaUpdate(Owner.class);
            var root = update.from(Owner.class);
            update.set("label", "after").where(root.get("shared").in(List.of(em.find(SharedTarget.class, 11L))));
            Assert.assertEquals(1, em.createQuery(update).executeUpdate());
        });
        checkReview(reviewOther, Owner.class, "after");
    }

    @Test
    public void embeddedId() {
        otherUpdate("o.details.dep.id = :v", em -> 11L);
    }

    @Test
    public void embeddedEq() {
        otherUpdate("o.details.dep = :v", em -> em.find(ExtraDepartment.class, 11L));
    }

    @Test
    public void sharedRelationshipCollectionParameter() {
        otherUpdate("o.shared IN :v", em -> List.of(em.find(SharedTarget.class, 11L)));
    }

    @Test
    public void compoundEq() {
        otherUpdate("o.department = :v", em -> em.find(Department.class, new DeptId(7, 41)));
    }

    @Test
    public void compoundNum() {
        otherUpdate("o.department.num = :v", em -> 41L);
    }

    @Test
    public void naturalEq() {
        otherUpdate("o.naturalDepartment = :v", em -> em.find(NaturalDepartment.class, 1L));
    }

    @Test
    public void naturalId() {
        otherUpdate("o.naturalDepartment.id = :v", em -> 1L);
    }

    @Test
    public void amountNe() {
        otherUpdate("o.amountDepartment <> :v", em -> em.find(AmountDepartment.class, new BigDecimal("1.10")));
    }

    @Test
    public void amountEq() {
        otherUpdate("o.amountDepartment = :v", em -> em.find(AmountDepartment.class, new BigDecimal("1.20")));
    }

    @Test
    public void compoundNotEqual() {
        otherUpdate("o.department <> :v", em -> em.find(Department.class, new DeptId(7, 42)));
    }

    @Test
    public void amountNotIn() {
        otherUpdate("o.amountDepartment NOT IN :v",
                em -> List.of(em.find(AmountDepartment.class, new BigDecimal("1.10"))));
    }

    private void seedReviewOther() {
        reviewOther.runInTransaction(em -> {
            em.createQuery("DELETE FROM ReviewOwner").executeUpdate();
            em.createQuery("DELETE FROM SharedTarget").executeUpdate();
            em.createQuery("DELETE FROM ExtraDepartment").executeUpdate();
            SharedTarget third = new SharedTarget();
            third.id = 13;
            em.persist(third);
            em.createQuery("DELETE FROM ReviewDepartment").executeUpdate();
            em.createQuery("DELETE FROM NaturalDepartment").executeUpdate();
            em.createQuery("DELETE FROM AmountDepartment").executeUpdate();
            for (long id = 1; id <= 2; id++) {
                Department department = new Department();
                department.tenant = 7;
                department.num = 40 + id;
                em.persist(department);
                NaturalDepartment natural = new NaturalDepartment();
                natural.id = id;
                natural.code = 100 + id;
                em.persist(natural);
                AmountDepartment amount = new AmountDepartment();
                amount.id = new BigDecimal(id == 1 ? "1.20" : "1.10");
                em.persist(amount);
                Owner owner = new Owner();
                SharedTarget shared = new SharedTarget();
                shared.id = id + 10;
                em.persist(shared);
                owner.shared = shared;
                ExtraDepartment extra = new ExtraDepartment();
                extra.id = id + 10;
                em.persist(extra);
                owner.details = new Detail();
                owner.details.dep = extra;
                owner.details.note = "text";
                owner.id = id;
                owner.department = department;
                owner.naturalDepartment = natural;
                owner.amountDepartment = amount;
                owner.label = "before";
                em.persist(owner);
            }
        });
        reviewOther.getCache().evictAll();
        Assert.assertEquals("before", readReview(reviewOther, Owner.class, 1L));
        Assert.assertEquals("before", readReview(reviewOther, Owner.class, 2L));
    }

    private void otherUpdate(String predicate, Function<EntityManager, Object> value) {
        seedReviewOther();
        reviewOther.runInTransaction(em -> {
            Object parameter = value.apply(em);
            Assert.assertNotNull(parameter);
            Assert.assertEquals(1, em.createQuery("UPDATE ReviewOwner o SET o.label='after' WHERE " + predicate)
                    .setParameter("v", parameter)
                    .executeUpdate());
        });
        checkReview(reviewOther, Owner.class, "after");
    }

    @Entity(name = "ReviewOwner")
    @Table(name = "R3561_OWNER")
    @Cache(isolation = CacheIsolationType.PROTECTED)
    public static class Owner {
        @Id
        public long id;
        public String label;
        @Embedded
        public Detail details;
        @ManyToOne
        public SharedTarget shared;

        @ManyToOne
        @JoinColumns({
                @JoinColumn(name = "TEN", referencedColumnName = "TENANT"),
                @JoinColumn(name = "DEPT", referencedColumnName = "DNUM")
        })
        public Department department;

        @ManyToOne
        @JoinColumn(name = "CODE_FK", referencedColumnName = "CODE")
        public NaturalDepartment naturalDepartment;

        @ManyToOne
        public AmountDepartment amountDepartment;
    }

    @Entity(name = "ReviewDepartment")
    @Table(name = "R3561_DEPT")
    @IdClass(DeptId.class)
    @Cache(isolation = CacheIsolationType.ISOLATED)
    public static class Department {
        @Id
        @Column(name = "TENANT")
        public long tenant;

        @Id
        @Column(name = "DNUM")
        public long num;
    }

    public static class DeptId implements Serializable {
        public long tenant;
        public long num;

        public DeptId() {
        }

        DeptId(long tenant, long num) {
            this.tenant = tenant;
            this.num = num;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof DeptId department && department.tenant == tenant && department.num == num;
        }

        @Override
        public int hashCode() {
            return Objects.hash(tenant, num);
        }
    }

    @Entity(name = "NaturalDepartment")
    @Table(name = "R3561_NAT")
    @Cache(isolation = CacheIsolationType.ISOLATED)
    public static class NaturalDepartment {
        @Id
        public long id;

        @Column(name = "CODE", unique = true, nullable = false)
        public long code;
    }

    @Entity(name = "AmountDepartment")
    @Table(name = "R3561_AMT")
    @Cache(isolation = CacheIsolationType.ISOLATED)
    public static class AmountDepartment {
        @Id
        @Column(precision = 9, scale = 2)
        public BigDecimal id;
    }

    @Entity(name = "ExtraDepartment")
    @Table(name = "R3561_EXT")
    @Cache(isolation = CacheIsolationType.ISOLATED)
    public static class ExtraDepartment {
        @Id
        public long id;
    }

    @Entity(name = "SharedTarget")
    @Table(name = "R3561_SHARED")
    @Cache(isolation = CacheIsolationType.SHARED)
    public static class SharedTarget {
        @Id
        public long id;
    }

    @Embeddable
    public static class Detail {
        @ManyToOne
        @JoinColumn(name = "EXTRA_FK")
        public ExtraDepartment dep;

        public String note;
    }
}
