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
package org.eclipse.persistence.jpa.test.query;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.CriteriaUpdate;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.query.model.EnumFunctionEntity;
import org.eclipse.persistence.jpa.test.query.model.EnumFunctionStatus;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * An enum literal or parameter that is an argument of CASE, COALESCE or NULLIF must be converted
 * through the enum mapping of the attribute it is compared with or assigned to (issue #2848).
 * A number argument of these functions must keep the numeric promotion of the database, so a
 * constant or parameter of a different number type is not converted through the attribute mapping.
 * <p>
 * Rows before each test: 1 PENDING, 2 PENDING, 3 DONE; tests named Nested also add 4 with a null
 * status, so the database evaluates the fallback of COALESCE and of the nested CASE.
 */
@RunWith(EmfRunner.class)
public class TestQueryEnumFunctionArguments {

    private static final String STATUS = EnumFunctionStatus.class.getName() + ".";

    // Two-character CJK values, six UTF-8 bytes each: a VARCHAR cast sized in Java characters
    // truncates them silently on a database measuring VARCHAR lengths in bytes (review of PR #2850).
    private static final String CJK_FIRST = "\u6F22\u754C";
    private static final String CJK_SECOND = "\u65E5\u672C";

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { EnumFunctionEntity.class })
    private EntityManagerFactory emf;

    @Test
    public void testUpdateSetSearchedCaseLiterals() {
        int rows = executeUpdate("UPDATE EnumFunctionEntity e SET e.status = CASE WHEN e.id = 1 THEN "
                + STATUS + "DONE ELSE " + STATUS + "PENDING END", null);
        Assert.assertEquals(3, rows);
        assertStatusColumn("DONE", "PENDING", "PENDING");
        assertStatusRoundTrip("DONE", "PENDING", "PENDING");
    }

    @Test
    public void testUpdateSetSearchedCaseBothParameters() {
        // With the binding disabled for the result arguments of a CASE, Db2 inlines both parameter
        // values as literals and unifies them to a fixed CHAR of the longest branch, storing the
        // shorter value padded: both branches must keep a variable-length type and both entities
        // must reload through the enum conversion (review of PR #2850).
        inTransaction(em -> {
            Query query = em.createQuery("UPDATE EnumFunctionEntity e SET e.status = CASE WHEN e.id = 1 THEN :one ELSE :two END");
            query.setParameter("one", EnumFunctionStatus.DONE);
            query.setParameter("two", EnumFunctionStatus.PENDING);
            Assert.assertEquals(3, query.executeUpdate());
            return null;
        });
        assertStatusColumn("DONE", "PENDING", "PENDING");
        assertStatusRoundTrip("DONE", "PENDING", "PENDING");
    }

    @Test
    public void testUpdateSetSearchedCaseMultibyteLiterals() {
        // The Db2 cast typing the CASE branches must preserve the whole value: sized in Java
        // characters it allows two bytes on a database counting them, so the update silently
        // stores a truncated String the attribute cannot read back (review of PR #2850).
        int rows = executeUpdate("UPDATE EnumFunctionEntity e SET e.val = CASE WHEN e.id = 1 THEN '"
                + CJK_FIRST + "' ELSE '" + CJK_SECOND + "' END", null);
        Assert.assertEquals(3, rows);
        assertValRoundTrip(CJK_FIRST, CJK_SECOND, CJK_SECOND);
    }

    @Test
    public void testUpdateSetSimpleCaseLiteral() {
        int rows = executeUpdate("UPDATE EnumFunctionEntity e SET e.status = CASE e.id WHEN 1 THEN "
                + STATUS + "DONE ELSE e.status END", null);
        Assert.assertEquals(3, rows);
        assertStatusColumn("DONE", "PENDING", "DONE");
    }

    @Test
    public void testUpdateSetCoalesceLiteral() {
        int rows = executeUpdate("UPDATE EnumFunctionEntity e SET e.status = COALESCE(NULLIF(e.status, e.status), "
                + STATUS + "DONE)", null);
        Assert.assertEquals(3, rows);
        assertStatusColumn("DONE", "DONE", "DONE");
    }

    @Test
    public void testUpdateSetCoalesceParameter() {
        int rows = executeUpdate("UPDATE EnumFunctionEntity e SET e.status = COALESCE(NULLIF(e.status, e.status), :status)",
                EnumFunctionStatus.DONE);
        Assert.assertEquals(3, rows);
        assertStatusColumn("DONE", "DONE", "DONE");
    }

    @Test
    public void testUpdateSetNullIfLiteral() {
        int rows = executeUpdate("UPDATE EnumFunctionEntity e SET e.status = NULLIF(e.status, " + STATUS + "DONE)", null);
        Assert.assertEquals(3, rows);
        assertStatusColumn("PENDING", "PENDING", null);
    }

    @Test
    public void testSelectComparedWithSearchedCaseLiterals() {
        List<Integer> ids = selectIds("SELECT e FROM EnumFunctionEntity e WHERE e.status = CASE WHEN e.id = 1 THEN "
                + STATUS + "PENDING ELSE " + STATUS + "DONE END", null);
        Assert.assertEquals(Arrays.asList(1, 3), ids);
    }

    @Test
    public void testSelectCoalesceLiteralComparedWithLiteral() {
        List<Integer> ids = selectIds("SELECT e FROM EnumFunctionEntity e WHERE COALESCE(e.status, "
                + STATUS + "PENDING) = " + STATUS + "DONE", null);
        Assert.assertEquals(Collections.singletonList(3), ids);
    }

    @Test
    public void testSelectNullIfLiteralIsNull() {
        List<Integer> ids = selectIds("SELECT e FROM EnumFunctionEntity e WHERE NULLIF(e.status, "
                + STATUS + "DONE) IS NULL", null);
        Assert.assertEquals(Collections.singletonList(3), ids);
    }

    @Test
    public void testSelectParameterComparedWithNullIfParameter() {
        // A parameter on both sides of the comparison must not make the local bases reference each other
        List<Integer> ids = selectIds("SELECT e FROM EnumFunctionEntity e WHERE :status = NULLIF(:status, e.status)",
                EnumFunctionStatus.PENDING);
        Assert.assertEquals(Collections.singletonList(3), ids);
    }

    @Test
    public void testSelectLiteralComparedWithNullIfLiteral() {
        List<Integer> ids = selectIds("SELECT e FROM EnumFunctionEntity e WHERE " + STATUS + "PENDING = NULLIF("
                + STATUS + "PENDING, e.status)", null);
        Assert.assertEquals(Collections.singletonList(3), ids);
    }

    @Test
    public void testSelectParameterComparedWithCaseParameter() {
        List<Integer> ids = selectIds("SELECT e FROM EnumFunctionEntity e WHERE :status = CASE WHEN e.id = 1 THEN e.status ELSE :status END",
                EnumFunctionStatus.DONE);
        Assert.assertEquals(Arrays.asList(2, 3), ids);
    }

    @Test
    public void testCriteriaCoalesceValueComparedWithValue() {
        List<Integer> ids = inTransaction(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            Path<EnumFunctionStatus> status = root.get("status");
            cq.where(cb.equal(cb.coalesce(status, EnumFunctionStatus.PENDING), EnumFunctionStatus.DONE));
            return ids(em.createQuery(cq).getResultList());
        });
        Assert.assertEquals(Collections.singletonList(3), ids);
    }

    @Test
    public void testCriteriaComparedWithSelectCaseValues() {
        List<Integer> ids = inTransaction(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            Path<EnumFunctionStatus> status = root.get("status");
            cq.where(cb.equal(status, cb.<EnumFunctionStatus>selectCase()
                    .when(cb.equal(root.get("id"), 1), EnumFunctionStatus.PENDING)
                    .otherwise(EnumFunctionStatus.DONE)));
            return ids(em.createQuery(cq).getResultList());
        });
        Assert.assertEquals(Arrays.asList(1, 3), ids);
    }

    @Test
    public void testCriteriaUpdateSetNullIfValue() {
        int rows = inTransaction(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaUpdate<EnumFunctionEntity> cu = cb.createCriteriaUpdate(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cu.from(EnumFunctionEntity.class);
            Path<EnumFunctionStatus> status = root.get("status");
            cu.set(status, cb.nullif(status, EnumFunctionStatus.DONE));
            return em.createQuery(cu).executeUpdate();
        });
        Assert.assertEquals(3, rows);
        assertStatusColumn("PENDING", "PENDING", null);
    }

    @Test
    public void testSelectCoalesceNestedSearchedCaseLiteral() {
        // The null status of row 4 makes the database evaluate the fallback of COALESCE, so the
        // enum mapping must reach the branches of the nested CASE.
        List<Integer> ids = inTransactionWithNullStatus(em -> ids(
                em.createQuery("SELECT e FROM EnumFunctionEntity e WHERE COALESCE(e.status, CASE WHEN e.id = 4 THEN "
                        + STATUS + "DONE ELSE " + STATUS + "PENDING END) = " + STATUS + "DONE",
                        EnumFunctionEntity.class).getResultList()));
        Assert.assertEquals(Arrays.asList(3, 4), ids);
    }

    @Test
    public void testSelectCoalesceNestedSearchedCaseLiteralOrdinal() {
        // Control: an @Enumerated(ORDINAL) attribute keeps converting its branches to ordinals.
        List<Integer> ids = inTransactionWithNullStatus(em -> ids(
                em.createQuery("SELECT e FROM EnumFunctionEntity e WHERE COALESCE(e.ordinalStatus, CASE WHEN e.id = 4 THEN "
                        + STATUS + "DONE ELSE " + STATUS + "PENDING END) = " + STATUS + "DONE",
                        EnumFunctionEntity.class).getResultList()));
        Assert.assertEquals(Arrays.asList(3, 4), ids);
    }

    @Test
    public void testUpdateSetCoalesceNestedSearchedCaseLiteral() {
        int rows = inTransactionWithNullStatus(em -> em.createQuery(
                "UPDATE EnumFunctionEntity e SET e.status = COALESCE(NULLIF(e.status, e.status), CASE WHEN e.id = 4 THEN "
                        + STATUS + "DONE ELSE " + STATUS + "PENDING END)").executeUpdate());
        Assert.assertEquals(4, rows);
        assertStatusColumn("PENDING", "PENDING", "PENDING", "DONE");
        assertStatusRoundTrip("PENDING", "PENDING", "PENDING", "DONE");
    }

    @Test
    public void testUpdateSetSearchedCaseLiteralOrdinal() {
        int rows = executeUpdate("UPDATE EnumFunctionEntity e SET e.ordinalStatus = CASE WHEN e.id = 1 THEN "
                + STATUS + "DONE ELSE " + STATUS + "PENDING END", null);
        Assert.assertEquals(3, rows);
        assertOrdinals(1, 0, 0);
    }

    @Test
    public void testSelectCoalesceIntegerComparedWithDecimalLiteral() {
        // The decimal must not be converted through the integer mapping, it is bound unchanged as
        // it is without this change. The database still handles the comparison: H2 promotes and
        // returns no rows (1 is not 1.5), Derby coerces the parameter of an integer expression
        // (it does so already without this change).
        List<Integer> expected = isDerby() ? Collections.singletonList(1) : Collections.emptyList();
        Assert.assertEquals(expected, selectIds("SELECT e FROM EnumFunctionEntity e WHERE COALESCE(e.id, 0) = 1.5", null));
        Assert.assertEquals(expected, selectIds("SELECT e FROM EnumFunctionEntity e WHERE 1.5 = COALESCE(e.id, 0)", null));
    }

    @Test
    public void testSelectCoalesceIntegerComparedWithDecimalParameter() {
        List<Integer> expected = isDerby() ? Collections.singletonList(1) : Collections.emptyList();
        Assert.assertEquals(expected, selectIds("SELECT e FROM EnumFunctionEntity e WHERE COALESCE(e.id, 0) = :status", 1.5));
    }

    @Test
    public void testSelectNullIfIntegerComparedWithDecimalLiteral() {
        List<Integer> expected = isDerby() ? Collections.singletonList(1) : Collections.emptyList();
        Assert.assertEquals(expected, selectIds("SELECT e FROM EnumFunctionEntity e WHERE NULLIF(e.id, 1.5) IS NULL", null));
    }

    @Test
    public void testSelectCoalesceIntegerComparedWithIntegerLiteral() {
        // Control: a number of the mapped class is compared unchanged, COALESCE still returns row 1.
        List<Integer> ids = selectIds("SELECT e FROM EnumFunctionEntity e WHERE COALESCE(e.id, 0) = 1", null);
        Assert.assertEquals(Collections.singletonList(1), ids);
    }

    @Test
    public void testSelectNullIfIntegerComparedWithIntegerLiteral() {
        List<Integer> ids = selectIds("SELECT e FROM EnumFunctionEntity e WHERE NULLIF(e.id, 1) IS NULL", null);
        Assert.assertEquals(Collections.singletonList(1), ids);
    }

    @Test
    public void testUpdateWhereNullIfIntegerWithDecimalParameter() {
        // The review's wrong-row update: converting the Double through the integer mapping binds
        // 1, so NULLIF(id, 1) IS NULL matches row 1 and the update silently clears its status.
        // Bound unchanged the database promotes the number, 1 is not 1.5, and no row matches;
        // Derby coerces the decimal and matches row 1 with and without this change.
        int rows = executeUpdate("UPDATE EnumFunctionEntity e SET e.status = NULL WHERE NULLIF(e.id, :status) IS NULL", 1.5);
        if (isDerby()) {
            Assert.assertEquals(1, rows);
            assertStatusColumn(null, "PENDING", "DONE");
        } else {
            Assert.assertEquals(0, rows);
            assertStatusColumn("PENDING", "PENDING", "DONE");
        }
    }

    @Test
    public void testUpdateWhereNullIfIntegerWithIntegerParameter() {
        // Control: a parameter of the mapped class still matches row 2 and clears its status.
        int rows = executeUpdate("UPDATE EnumFunctionEntity e SET e.status = NULL WHERE NULLIF(e.id, :status) IS NULL", 2);
        Assert.assertEquals(1, rows);
        assertStatusColumn("PENDING", null, "DONE");
    }

    @Test
    public void testSelectComparedWithSearchedCaseDecimalLiterals() {
        // The decimals are arguments of the CASE: converted through the integer attribute they
        // are truncated to the ids 1 and 2 (the review's regression); bound unchanged, as on
        // master, no row matches on any tested database.
        Assert.assertEquals(Collections.emptyList(), selectIds("SELECT e FROM EnumFunctionEntity e WHERE e.id = CASE WHEN e.id = 1 THEN 1.5 ELSE 2.5 END", null));
    }

    @Test
    public void testSelectComparedWithCoalesceOfLengthAndInteger() {
        // The integer attribute the COALESCE is compared with must not convert the string
        // argument of LENGTH: LENGTH('abc') is 3, so only row 3 matches.
        Assert.assertEquals(Collections.singletonList(3),
                selectIds("SELECT e FROM EnumFunctionEntity e WHERE e.id = COALESCE(LENGTH('abc'), e.id)", null));
    }

    private int executeUpdate(String jpql, Object value) {
        return inTransaction(em -> {
            Query query = em.createQuery(jpql);
            if (value != null) {
                query.setParameter("status", value);
            }
            return query.executeUpdate();
        });
    }

    private List<Integer> selectIds(String jpql, Object value) {
        return inTransaction(em -> {
            TypedQuery<EnumFunctionEntity> query = em.createQuery(jpql, EnumFunctionEntity.class);
            if (value != null) {
                query.setParameter("status", value);
            }
            return ids(query.getResultList());
        });
    }

    private <T> T inTransaction(Function<EntityManager, T> work) {
        populate();
        return runInTransaction(work);
    }

    private <T> T inTransactionWithNullStatus(Function<EntityManager, T> work) {
        populateWithNullStatus();
        return runInTransaction(work);
    }

    private <T> T runInTransaction(Function<EntityManager, T> work) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            T result = work.apply(em);
            em.getTransaction().commit();
            return result;
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private void populate() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM EnumFunctionEntity e").executeUpdate();
            em.persist(new EnumFunctionEntity(1, EnumFunctionStatus.PENDING));
            em.persist(new EnumFunctionEntity(2, EnumFunctionStatus.PENDING));
            em.persist(new EnumFunctionEntity(3, EnumFunctionStatus.DONE));
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
        emf.getCache().evictAll();
    }

    /**
     * Rows 1 PENDING, 2 PENDING, 3 DONE and 4 with a null status, so a COALESCE or nested CASE
     * fallback is evaluated by the database.
     */
    private void populateWithNullStatus() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM EnumFunctionEntity e").executeUpdate();
            em.persist(new EnumFunctionEntity(1, EnumFunctionStatus.PENDING));
            em.persist(new EnumFunctionEntity(2, EnumFunctionStatus.PENDING));
            em.persist(new EnumFunctionEntity(3, EnumFunctionStatus.DONE));
            em.persist(new EnumFunctionEntity(4, null));
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
        emf.getCache().evictAll();
    }

    /**
     * Reads the column directly, so a value written without the enum conversion (an ordinal) is detected.
     */
    private void assertStatusColumn(String... expected) {
        assertColumn("STATUS", expected);
    }

    /**
     * Reloads the entities after clearing the persistence context and evicting the shared
     * cache: a stored value the conversion cannot read back - a Db2 CASE result unified to
     * CHAR keeps the shorter branch name padded with blanks (review of PR #2850) - is
     * rejected here, although the native comparison above may still pass.
     */
    private void assertStatusRoundTrip(String... expected) {
        EntityManager em = emf.createEntityManager();
        try {
            em.clear();
            emf.unwrap(EntityManagerFactoryImpl.class).getDatabaseSession()
                    .getIdentityMapAccessor().initializeAllIdentityMaps();
            List<String> names = new ArrayList<>();
            for (int id = 1; id <= expected.length; id++) {
                EnumFunctionStatus status = em.find(EnumFunctionEntity.class, id).getStatus();
                names.add(status == null ? null : status.name());
            }
            Assert.assertEquals(Arrays.asList(expected), names);
        } finally {
            em.close();
        }
    }

    /**
     * Reloads the String attribute: a CASE branch truncated by the Db2 VARCHAR cast reads back
     * as another String here, although the update itself reports the row changed.
     */
    private void assertValRoundTrip(String... expected) {
        EntityManager em = emf.createEntityManager();
        try {
            em.clear();
            emf.unwrap(EntityManagerFactoryImpl.class).getDatabaseSession()
                    .getIdentityMapAccessor().initializeAllIdentityMaps();
            List<String> values = new ArrayList<>();
            for (int id = 1; id <= expected.length; id++) {
                values.add(em.find(EnumFunctionEntity.class, id).getVal());
            }
            Assert.assertEquals(Arrays.asList(expected), values);
        } finally {
            em.close();
        }
    }

    private void assertColumn(String column, Object... expected) {
        EntityManager em = emf.createEntityManager();
        try {
            List<?> rows = em.createNativeQuery("SELECT " + column + " FROM ENUM_FUNCTION_ENTITY ORDER BY ID").getResultList();
            Assert.assertEquals(Arrays.asList(expected), rows);
        } finally {
            em.close();
        }
    }

    /**
     * Compares the numbers by value: a native query returns the ordinals as BigDecimal on Oracle.
     */
    private void assertOrdinals(int... expected) {
        EntityManager em = emf.createEntityManager();
        try {
            List<?> rows = em.createNativeQuery("SELECT STATUS_ORD FROM ENUM_FUNCTION_ENTITY ORDER BY ID").getResultList();
            List<Integer> values = new ArrayList<>(rows.size());
            for (Object row : rows) {
                values.add(row == null ? null : ((Number) row).intValue());
            }
            List<Integer> expectedValues = new ArrayList<>(expected.length);
            for (int value : expected) {
                expectedValues.add(value);
            }
            Assert.assertEquals(expectedValues, values);
        } finally {
            em.close();
        }
    }

    private static List<Integer> ids(List<EnumFunctionEntity> entities) {
        List<Integer> ids = new ArrayList<>();
        for (EnumFunctionEntity entity : entities) {
            ids.add(entity.getId());
        }
        Collections.sort(ids);
        return ids;
    }

    /**
     * Derby coerces a decimal parameter compared with an integer expression, other tested
     * databases promote the operands; the fix does not change either behavior.
     */
    private boolean isDerby() {
        return ((org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl) emf).getServerSession().getPlatform().isDerby();
    }
}
