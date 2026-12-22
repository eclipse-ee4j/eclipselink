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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.CriteriaUpdate;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.ParameterExpression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.expressions.ArgumentListFunctionExpression;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.PUPropertiesProvider;
import org.eclipse.persistence.jpa.test.query.model.EnumFunctionEntity;
import org.eclipse.persistence.jpa.test.query.model.EnumFunctionStatus;
import org.eclipse.persistence.queries.ReportQuery;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * An enum literal or parameter that is an argument of CASE, COALESCE or NULLIF must be converted
 * through the enum mapping of the attribute it is compared with or assigned to (issue #2848).
 * A number argument of these functions must keep the numeric promotion of the database, so a
 * constant of a different number type is not converted through the attribute mapping, element by
 * element for a collection. A parameter keeps the inferred conversion until it is bound, when its
 * class is known, so a converted number attribute still converts it and a decimal is not truncated.
 * A conversion belongs to one use of an expression, and a
 * conversion the caller supplied, or that would modify the value of the application, is preserved.
 * <p>
 * Rows before each test: 1 PENDING, 2 PENDING, 3 DONE; tests named Nested also add 4 with a null
 * status, so the database evaluates the fallback of COALESCE and of the nested CASE. Tests for a
 * reused expression use rows 1 and 2 with the plain and the converted String attribute, those for
 * a temporal value row 1 with the value of the temporal attribute, the native number tests and the
 * COALESCE completed after the comparison rely on null number columns so the database evaluates
 * the fallback that carries its own conversion.
 */
@RunWith(EmfRunner.class)
public class TestQueryEnumFunctionArguments implements PUPropertiesProvider {

    private static final String STATUS = EnumFunctionStatus.class.getName() + ".";

    // Two-character CJK values, six UTF-8 bytes each: a VARCHAR cast sized in Java characters
    // truncates them silently on a database measuring VARCHAR lengths in bytes (review of PR #2850).
    private static final String CJK_FIRST = "\u6F22\u754C";
    private static final String CJK_SECOND = "\u65E5\u672C";

    // Values for the plain and the converted String attribute: the converted one is stored
    // prefixed, so a comparison bound without its conversion does not match the row.
    private static final String SHARED = "shared";
    private static final String OTHER = "other";
    // 2025-01-01T00:00:00.000, the stored value of the temporal attribute.
    private static final long SECONDS_IN_2025 = 1_735_689_600_000L;

    @Emf(createTables = DDLGen.DROP_CREATE, classes = { EnumFunctionEntity.class,
            EnumFunctionEntity.PrefixedStringConverter.class, EnumFunctionEntity.NormalizingDateConverter.class,
            EnumFunctionEntity.AddHundredConverter.class, EnumFunctionEntity.CentsConverter.class })
    private EntityManagerFactory emf;

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        // SQL Server needs NVARCHAR for this fixture's Unicode values under a Latin1 collation.
        if (System.getProperty(PersistenceUnitProperties.JDBC_URL, "").startsWith("jdbc:sqlserver:")) {
            return Map.of(PersistenceUnitProperties.TARGET_DATABASE_PROPERTIES,
                    "UseNationalCharacterVaryingTypeForString=true");
        }
        return Map.of();
    }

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

    // --- review of PR #2850 of Dec 9 ---

    @Test
    public void testUpdateWhereCoalesceIntegerInDecimalCollectionParameter() {
        // Every element of a collection parameter must keep the numeric promotion: converted
        // through the integer mapping the decimals are truncated and the update clears the status
        // of rows 1 and 2, which the database leaves untouched.
        int rows = executeUpdate("UPDATE EnumFunctionEntity e SET e.status = NULL WHERE COALESCE(e.id, 0) IN :values",
                "values", Arrays.asList(1.5, 2.5));
        Assert.assertEquals(expectedNoRows(), rows);
        if (isDerby()) {
            assertStatusColumn(null, null, "DONE");
        } else {
            assertStatusColumn("PENDING", "PENDING", "DONE");
        }
    }

    @Test
    public void testSelectWhereCoalesceIntegerNotInDecimalCollectionParameter() {
        // Truncated to [1, 2] the NOT IN returns only row 3.
        List<Integer> ids = selectIds("SELECT e FROM EnumFunctionEntity e WHERE COALESCE(e.id, 0) NOT IN :values",
                "values", Arrays.asList(1.5, 2.5));
        Assert.assertEquals(isDerby() ? Collections.singletonList(3) : Arrays.asList(1, 2, 3), ids);
    }

    @Test
    public void testSelectWhereCoalesceIntegerInMixedCollectionParameter() {
        // A list of both an integer and a decimal: the integer still matches row 1, the decimal
        // must not be truncated to match row 2.
        List<Integer> ids = selectIds("SELECT e FROM EnumFunctionEntity e WHERE COALESCE(e.id, 0) IN :values",
                "values", Arrays.asList(1, 2.5));
        Assert.assertEquals(expectedRowOne(), ids);
    }

    @Test
    public void testCriteriaSharedLiteralComparedWithPlainAndConvertedAttribute() {
        // The literal is converted once through the plain String attribute and once through the
        // converted one: the conversion of each use must not change the other.
        List<Integer> ids = inTransactionWithStrings(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            Expression<String> literal = cb.literal(SHARED);
            cq.where(cb.or(cb.equal(root.get("val"), literal), cb.equal(root.get("convertedVal"), literal)));
            return ids(em.createQuery(cq).getResultList());
        });
        Assert.assertEquals(Arrays.asList(1, 2), ids);
    }

    @Test
    public void testCriteriaEquivalentCasesComparedWithPlainAndConvertedAttribute() {
        // Control: the same query built from two equivalent CASE expressions.
        List<Integer> ids = inTransactionWithStrings(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            cq.where(cb.or(cb.equal(root.get("val"), sharedValueCase(cb, root)),
                    cb.equal(root.get("convertedVal"), sharedValueCase(cb, root))));
            return ids(em.createQuery(cq).getResultList());
        });
        Assert.assertEquals(Arrays.asList(1, 2), ids);
    }

    @Test
    public void testCriteriaSharedCaseComparedWithPlainAndConvertedAttribute() {
        // The whole CASE expression is used twice: as with a literal, its conversion must belong
        // to each use.
        List<Integer> ids = inTransactionWithStrings(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            Expression<String> caseExpression = sharedValueCase(cb, root);
            cq.where(cb.or(cb.equal(root.get("val"), caseExpression),
                    cb.equal(root.get("convertedVal"), caseExpression)));
            return ids(em.createQuery(cq).getResultList());
        });
        Assert.assertEquals(Arrays.asList(1, 2), ids);
    }

    @Test
    public void testCriteriaSharedCaseOnTheLeftComparedWithPlainAndConvertedAttribute() {
        // The CASE is the left operand of both equalities and the predicates are swapped: as with
        // the right operand, the conversion of each use must not change the other (review of
        // PR #2850).
        List<Integer> ids = inTransactionWithStrings(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> criteria = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = criteria.from(EnumFunctionEntity.class);
            Expression<String> caseExpression = sharedValueCase(cb, root);
            criteria.where(cb.or(cb.equal(caseExpression, root.get("val")),
                    cb.equal(caseExpression, root.get("convertedVal"))));
            return ids(em.createQuery(criteria).getResultList());
        });
        Assert.assertEquals(Arrays.asList(1, 2), ids);
        List<Integer> swapped = inTransactionWithStrings(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> criteria = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = criteria.from(EnumFunctionEntity.class);
            Expression<String> caseExpression = sharedValueCase(cb, root);
            criteria.where(cb.or(cb.equal(caseExpression, root.get("convertedVal")),
                    cb.equal(caseExpression, root.get("val"))));
            return ids(em.createQuery(criteria).getResultList());
        });
        Assert.assertEquals(ids, swapped);
    }

    // --- review of PR #2850 of Dec 18: an expression completed after the comparison is built ---

    @Test
    public void testCriteriaCoalesceCompletedAfterComparison() {
        // The COALESCE gets its fallback after the comparison is built: the query must use the
        // completed expression, row 1 matches through the fallback only, the null number column
        // makes the database evaluate it.
        List<Integer> ids = inTransaction(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            CriteriaBuilder.Coalesce<Integer> coalesce = cb.coalesce();
            coalesce.value(root.get("optionalNum"));
            cq.where(cb.equal(coalesce, root.get("id")));
            coalesce.value(1);
            return ids(em.createQuery(cq).getResultList());
        });
        Assert.assertEquals(Collections.singletonList(1), ids);
    }

    @Test
    public void testCriteriaCoalesceCompletedAfterComparisonOnTheRight() {
        // The completed COALESCE is the right operand of the comparison.
        List<Integer> ids = inTransaction(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            CriteriaBuilder.Coalesce<Integer> coalesce = cb.coalesce();
            coalesce.value(root.get("optionalNum"));
            cq.where(cb.equal(root.get("id"), coalesce));
            coalesce.value(1);
            return ids(em.createQuery(cq).getResultList());
        });
        Assert.assertEquals(Collections.singletonList(1), ids);
    }

    @Test
    public void testCriteriaSearchedCaseCompletedAfterComparison() {
        // The searched CASE gets its ELSE after the comparison is built: row 2 matches through the
        // ELSE only, each through the conversion of the converted attribute it is compared with.
        List<Integer> ids = inTransactionWithStrings(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            CriteriaBuilder.Case<String> valueCase = cb.selectCase();
            valueCase.when(cb.equal(root.get("id"), 1), OTHER);
            cq.where(cb.equal(valueCase, root.get("convertedVal")));
            valueCase.otherwise(SHARED);
            return ids(em.createQuery(cq).getResultList());
        });
        Assert.assertEquals(Arrays.asList(1, 2), ids);
    }

    @Test
    public void testCriteriaSearchedCaseCompletedAfterComparisonOnTheRight() {
        // The completed searched CASE is the right operand of the comparison.
        List<Integer> ids = inTransactionWithStrings(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            CriteriaBuilder.Case<String> valueCase = cb.selectCase();
            valueCase.when(cb.equal(root.get("id"), 1), OTHER);
            cq.where(cb.equal(root.get("convertedVal"), valueCase));
            valueCase.otherwise(SHARED);
            return ids(em.createQuery(cq).getResultList());
        });
        Assert.assertEquals(Arrays.asList(1, 2), ids);
    }

    @Test
    public void testCriteriaSimpleCaseCompletedAfterComparison() {
        // The simple CASE gets its ELSE after the comparison is built.
        List<Integer> ids = inTransactionWithStrings(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            CriteriaBuilder.SimpleCase<Integer, String> valueCase = cb.selectCase(root.get("id"));
            valueCase.when(1, OTHER);
            cq.where(cb.equal(valueCase, root.get("convertedVal")));
            valueCase.otherwise(SHARED);
            return ids(em.createQuery(cq).getResultList());
        });
        Assert.assertEquals(Arrays.asList(1, 2), ids);
    }

    @Test
    public void testCriteriaSimpleCaseCompletedAfterComparisonOnTheRight() {
        // The completed simple CASE is the right operand of the comparison.
        List<Integer> ids = inTransactionWithStrings(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            CriteriaBuilder.SimpleCase<Integer, String> valueCase = cb.selectCase(root.get("id"));
            valueCase.when(1, OTHER);
            cq.where(cb.equal(root.get("convertedVal"), valueCase));
            valueCase.otherwise(SHARED);
            return ids(em.createQuery(cq).getResultList());
        });
        Assert.assertEquals(Arrays.asList(1, 2), ids);
    }

    @Test
    public void testSelectNullIfDateParameterKeepsTheApplicationValue() {
        Date atSeconds = new Date(SECONDS_IN_2025);
        Date withMillis = new Date(SECONDS_IN_2025 + 123);
        inTransactionWithDates(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            ParameterExpression<Date> parameter = cb.parameter(Date.class);
            TypedQuery<EnumFunctionEntity> exact = em.createQuery(nullIfDateIsNull(cb, parameter));
            exact.setParameter(parameter, atSeconds);
            // A value at exact seconds matches the stored one, converted or not.
            Assert.assertEquals(Collections.singletonList(1), ids(exact.getResultList()));
            TypedQuery<EnumFunctionEntity> fractional = em.createQuery(nullIfDateIsNull(cb, parameter));
            fractional.setParameter(parameter, withMillis);
            fractional.getResultList();
            Assert.assertEquals(SECONDS_IN_2025 + 123, withMillis.getTime());
            return null;
        });
    }

    @Test
    public void testSelectNullIfDateLiteralKeepsTheApplicationValue() {
        Date withMillis = new Date(SECONDS_IN_2025 + 123);
        inTransactionWithDates(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            TypedQuery<EnumFunctionEntity> exact = em.createQuery(nullIfDateIsNull(cb, cb.literal(new Date(SECONDS_IN_2025))));
            Assert.assertEquals(Collections.singletonList(1), ids(exact.getResultList()));
            em.createQuery(nullIfDateIsNull(cb, cb.literal(withMillis))).getResultList();
            Assert.assertEquals(SECONDS_IN_2025 + 123, withMillis.getTime());
            return null;
        });
    }

    @Test
    public void testSerializedNullIfDateQueryKeepsTheApplicationValue() {
        // The same query executed directly and again after a Java serialization round trip: the
        // record of the wiring normalizing undoes must survive serialization, or the deserialized
        // query converts the value through the temporal mapping and the converter modifies the
        // object of the application (review of PR #2850).
        inTransactionWithDates(em -> {
            AbstractSession session = (AbstractSession) em.unwrap(JpaEntityManager.class).getActiveSession();
            Date fractional = new Date(SECONDS_IN_2025 + 123);
            List<?> control = (List<?>) session.executeQuery(nullIfDateReportQuery(), List.of(fractional));
            Assert.assertEquals(SECONDS_IN_2025 + 123, fractional.getTime());
            ReportQuery stored = roundTrip(nullIfDateReportQuery());
            Date supplied = new Date(SECONDS_IN_2025 + 123);
            List<?> rows = (List<?>) session.executeQuery(stored, List.of(supplied));
            Assert.assertEquals("the stored query modified its caller's Date",
                    SECONDS_IN_2025 + 123, supplied.getTime());
            Assert.assertEquals("the stored query selected different rows", control, rows);
            return null;
        });
    }

    @Test
    public void testNativeCoalesceKeepsAnExplicitConversion() {
        populate();
        // The fallback of the COALESCE is wired by the caller to a conversion of its own, exactly
        // as ArgumentListFunctionExpression preserves an explicit context: the mapping inferred
        // from the other argument must not replace it (review of PR #2850).
        EntityManager em = emf.createEntityManager();
        try {
            ExpressionBuilder builder = new ExpressionBuilder(EnumFunctionEntity.class) {
                @Override
                public Object getFieldValue(Object value, AbstractSession session) {
                    return value == null ? null : EnumFunctionEntity.PrefixedStringConverter.PREFIX + value;
                }
            };
            ArgumentListFunctionExpression coalesce = builder.get("val").coalesce(
                    Collections.singletonList(builder.get("val")));
            coalesce.addChild(builder.value(SHARED));
            ReportQuery query = new ReportQuery(EnumFunctionEntity.class, builder);
            query.addItem("value", coalesce);
            query.setSelectionCriteria(builder.get("id").equal(1));
            query.setShouldReturnSingleValue(true);
            query.setResultClass(String.class);
            for (boolean bind : Arrays.asList(false, true)) {
                query.setShouldBindAllParameters(bind);
                Object result = em.unwrap(JpaEntityManager.class).getActiveSession().executeQuery(query);
                Assert.assertEquals("bind=" + bind,
                        EnumFunctionEntity.PrefixedStringConverter.PREFIX + SHARED, result);
            }
        } finally {
            em.close();
        }
    }

    @Test
    public void testNativeCoalesceKeepsAnExplicitNumericConversion() {
        populate();
        // The fallback of the COALESCE is wired by the caller to a Number attribute with a
        // converter of its own (7 stored as 107): the plain Integer mapping inferred from the
        // first argument is of a different number class and must not replace it, the conversion
        // is the one the caller asked for (review of PR #2850).
        EntityManager em = emf.createEntityManager();
        try {
            ExpressionBuilder builder = new ExpressionBuilder(EnumFunctionEntity.class);
            ArgumentListFunctionExpression coalesce = builder.get("optionalNum").coalesce(
                    Collections.singletonList(builder.get("optionalNum")));
            coalesce.addChild(builder.get("mappedNum").value(7));
            ReportQuery query = new ReportQuery(EnumFunctionEntity.class, builder);
            query.addItem("value", coalesce);
            query.setSelectionCriteria(builder.get("id").equal(1));
            query.setShouldReturnSingleValue(true);
            query.setResultClass(Number.class);
            for (boolean bind : Arrays.asList(false, true)) {
                query.setShouldBindAllParameters(bind);
                Object result = em.unwrap(JpaEntityManager.class).getActiveSession().executeQuery(query);
                Assert.assertEquals("bind=" + bind, 107, ((Number) result).intValue());
            }
        } finally {
            em.close();
        }
    }

    // --- review of PR #2850 of Dec 22: a numeric parameter of COALESCE ---

    @Test
    public void testSelectCoalesceConvertedIntegerParameter() {
        // The parameter must convert through the price mapping (dollars to cents): bound
        // unchanged it matches the row stored for one hundredth of its value.
        List<Integer> ids = inTransactionWithPrices(em -> {
            TypedQuery<EnumFunctionEntity> query = em.createQuery(
                    "SELECT e FROM EnumFunctionEntity e WHERE COALESCE(:price, 0) = e.price",
                    EnumFunctionEntity.class);
            query.setParameter("price", 100);
            return ids(query.getResultList());
        });
        Assert.assertEquals(Collections.singletonList(2), ids);
    }

    @Test
    public void testUpdateWhereCoalesceConvertedIntegerParameter() {
        // The bulk update must target the same row as the select: the affected-row count is
        // one either way, only the row that changes shows the conversion.
        inTransactionWithPrices(em -> {
            Query query = em.createQuery(
                    "UPDATE EnumFunctionEntity e SET e.status = NULL WHERE COALESCE(:price, 0) = e.price");
            query.setParameter("price", 100);
            Assert.assertEquals(1, query.executeUpdate());
            return null;
        });
        assertStatusColumn("PENDING", null, "DONE");
    }

    @Test
    public void testCriteriaCoalesceConvertedIntegerParameter() {
        List<Integer> ids = inTransactionWithPrices(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<EnumFunctionEntity> cq = cb.createQuery(EnumFunctionEntity.class);
            Root<EnumFunctionEntity> root = cq.from(EnumFunctionEntity.class);
            ParameterExpression<Integer> price = cb.parameter(Integer.class, "price");
            cq.where(cb.equal(cb.coalesce(price, 0), root.get("price")));
            TypedQuery<EnumFunctionEntity> query = em.createQuery(cq);
            query.setParameter(price, 100);
            return ids(query.getResultList());
        });
        Assert.assertEquals(Collections.singletonList(2), ids);
    }

    @Test
    public void testSelectCoalesceNullIntegerParameter() {
        // Binding null must keep the numeric JDBC type of the attribute: with the type lost
        // the database rejects the null, and the fallback returns every row.
        List<Integer> ids = inTransaction(em -> {
            TypedQuery<EnumFunctionEntity> query = em.createQuery(
                    "SELECT e FROM EnumFunctionEntity e WHERE COALESCE(:id, e.id) = e.id ORDER BY e.id",
                    EnumFunctionEntity.class);
            query.setParameter("id", (Integer) null);
            return ids(query.getResultList());
        });
        Assert.assertEquals(Arrays.asList(1, 2, 3), ids);
    }

    /**
     * SELECT e.id FROM EnumFunctionEntity e WHERE NULLIF(e.dateVal, :at) IS NULL as an internal
     * query: ReportQuery so it can be serialized and executed again, the round trip of the review
     * (issue #2982, review of PR #2850).
     */
    private static ReportQuery nullIfDateReportQuery() {
        ExpressionBuilder builder = new ExpressionBuilder(EnumFunctionEntity.class);
        ReportQuery query = new ReportQuery(EnumFunctionEntity.class, builder);
        query.addAttribute("id");
        query.addArgument("at", Date.class);
        query.setShouldReturnWithoutReportQueryResult(true);
        query.setSelectionCriteria(builder.get("dateVal").nullIf(builder.getParameter("at")).isNull());
        return query;
    }

    private static ReportQuery roundTrip(ReportQuery query) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
                out.writeObject(query);
            }
            try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                return (ReportQuery) in.readObject();
            }
        } catch (IOException | ClassNotFoundException exception) {
            throw new AssertionError("serialization round trip of the query failed", exception);
        }
    }

    /**
     * SELECT e FROM EnumFunctionEntity e WHERE NULLIF(e.dateVal, value) IS NULL, the predicate of
     * the review: converting the value of a temporal attribute through the mapping modifies the
     * object it is given, so the conversion must copy it or not happen at all (issue #2982).
     */
    private static CriteriaQuery<EnumFunctionEntity> nullIfDateIsNull(CriteriaBuilder cb, Expression<Date> value) {
        CriteriaQuery<EnumFunctionEntity> criteria = cb.createQuery(EnumFunctionEntity.class);
        Root<EnumFunctionEntity> root = criteria.from(EnumFunctionEntity.class);
        criteria.where(cb.isNull(cb.nullif(root.<Date>get("dateVal"), value)));
        return criteria;
    }

    /**
     * CASE WHEN e.id = -1 THEN 'other' ELSE 'shared' END: always the entity value 'shared', which
     * the converted attribute stores prefixed.
     */
    private static Expression<String> sharedValueCase(CriteriaBuilder cb, Root<EnumFunctionEntity> root) {
        return cb.<String>selectCase().when(cb.equal(root.get("id"), -1), OTHER).otherwise(SHARED);
    }

    /**
     * Derby coerces a decimal compared with an integer expression to that type, as it does without
     * this change, so there [1.5, 2.5] matches the ids 1 and 2; other databases promote the number
     * and no row matches.
     */
    private List<Integer> expectedRowOne() {
        return isDerby() ? Arrays.asList(1, 2) : Collections.singletonList(1);
    }

    /** As {@link #expectedRowOne()}: on Derby the decimal list matches rows 1 and 2, elsewhere no row. */
    private int expectedNoRows() {
        return isDerby() ? 2 : 0;
    }

    private int executeUpdate(String jpql, Object value) {
        return executeUpdate(jpql, "status", value);
    }

    private int executeUpdate(String jpql, String parameter, Object value) {
        return inTransaction(em -> {
            Query query = em.createQuery(jpql);
            if (value != null) {
                query.setParameter(parameter, value);
            }
            return query.executeUpdate();
        });
    }

    private List<Integer> selectIds(String jpql, Object value) {
        return selectIds(jpql, "status", value);
    }

    private List<Integer> selectIds(String jpql, String parameter, Object value) {
        return inTransaction(em -> {
            TypedQuery<EnumFunctionEntity> query = em.createQuery(jpql, EnumFunctionEntity.class);
            if (value != null) {
                query.setParameter(parameter, value);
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

    private <T> T inTransactionWithStrings(Function<EntityManager, T> work) {
        populateStrings();
        return runInTransaction(work);
    }

    private <T> T inTransactionWithDates(Function<EntityManager, T> work) {
        populateDates();
        return runInTransaction(work);
    }

    private <T> T inTransactionWithPrices(Function<EntityManager, T> work) {
        populatePrices();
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
     * Rows 1 with the plain String attribute and 2 with the converted one: the same value on both
     * sides of a comparison must match both rows, each side through its own conversion.
     */
    private void populateStrings() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM EnumFunctionEntity e").executeUpdate();
            em.persist(new EnumFunctionEntity(1, SHARED, OTHER));
            em.persist(new EnumFunctionEntity(2, OTHER, SHARED));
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
     * Row 1 with the value of the temporal attribute at exact seconds, as the converter of the
     * attribute stores it.
     */
    private void populateDates() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM EnumFunctionEntity e").executeUpdate();
            EnumFunctionEntity entity = new EnumFunctionEntity(1, EnumFunctionStatus.PENDING);
            entity.setDateVal(new Date(SECONDS_IN_2025));
            em.persist(entity);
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
     * Rows 1 and 3 priced at 1 and row 2 at 100, stored as 100 and 10000 cents: a price
     * parameter bound without its conversion matches row 1 instead of row 2.
     */
    private void populatePrices() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            em.createQuery("DELETE FROM EnumFunctionEntity e").executeUpdate();
            EnumFunctionEntity first = new EnumFunctionEntity(1, EnumFunctionStatus.PENDING);
            first.setPrice(1);
            em.persist(first);
            EnumFunctionEntity second = new EnumFunctionEntity(2, EnumFunctionStatus.PENDING);
            second.setPrice(100);
            em.persist(second);
            EnumFunctionEntity third = new EnumFunctionEntity(3, EnumFunctionStatus.DONE);
            third.setPrice(1);
            em.persist(third);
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
