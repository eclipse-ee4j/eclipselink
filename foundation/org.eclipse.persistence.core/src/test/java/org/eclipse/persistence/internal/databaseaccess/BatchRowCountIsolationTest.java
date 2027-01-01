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
package org.eclipse.persistence.internal.databaseaccess;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectStreamClass;
import java.lang.reflect.Proxy;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.exceptions.OptimisticLockException;
import org.eclipse.persistence.platform.database.HANAPlatform;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchRowCountIsolationTest {
    private static final String SENTENCE =
            "One or more objects cannot be updated because it has changed or been deleted since it was last read";

    @Test
    void concurrentBatchesKeepTheirOwnZeroRowIndex() throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        Statement statementA = countingStatement(new int[] {1, 0}, barrier);
        Statement statementB = countingStatement(new int[] {0, 1}, barrier);
        DatabasePlatform platform = new DatabasePlatform();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<DatabasePlatform.BatchResult> futureA = executor.submit(() -> platform.executeBatch(statementA, true));
            Future<DatabasePlatform.BatchResult> futureB = executor.submit(() -> platform.executeBatch(statementB, true));
            DatabasePlatform.BatchResult resultA = futureA.get(5, TimeUnit.SECONDS);
            DatabasePlatform.BatchResult resultB = futureB.get(5, TimeUnit.SECONDS);

            assertArrayEquals(new int[] {1, 0}, resultA.rowCounts());
            assertArrayEquals(new int[] {0, 1}, resultB.rowCounts());
            assertEquals(-1, resultA.returnedCount());
            assertEquals(-1, resultB.returnedCount());
            assertEquals(List.of(List.of("a1")), ParameterizedSQLBatchWritingMechanism.failedParameterLists(
                    resultA.rowCounts(), List.of(List.of("a0"), List.of("a1"))));
            assertEquals(List.of(List.of("b0")), ParameterizedSQLBatchWritingMechanism.failedParameterLists(
                    resultB.rowCounts(), List.of(List.of("b0"), List.of("b1"))));
            assertEquals(List.of("sql-1"), DynamicSQLBatchWritingMechanism.failedSqlStrings(
                    resultA.rowCounts(), List.of("sql-0", "sql-1")));
            assertEquals(List.of("sql-0"), DynamicSQLBatchWritingMechanism.failedSqlStrings(
                    resultB.rowCounts(), List.of("sql-0", "sql-1")));
            assertEquals(List.of("sql-0", "sql-1"), DynamicSQLBatchWritingMechanism.failedSqlStrings(
                    new int[] {2, 0}, List.of("sql-0", "sql-1")));

            DatabasePlatform.BatchResult allPositive = platform.executeBatch(countingStatement(new int[] {9, 9}, null), true);
            assertEquals(2, allPositive.returnedCount());
            assertArrayEquals(new int[] {9, 9}, allPositive.rowCounts());
            assertArrayEquals(new int[] {1, 0}, resultA.rowCounts());
        } finally {
            stop(executor);
        }
    }

    @Test
    void reusedDriverBufferStaysClonedOnTheFirstResult() throws Exception {
        int[] buffer = {1, 0};
        Statement statement = countingStatement(buffer, null);
        DatabasePlatform platform = new DatabasePlatform();
        DatabasePlatform.BatchResult first = platform.executeBatch(statement, true);
        buffer[0] = 0;
        buffer[1] = 1;
        DatabasePlatform.BatchResult second = platform.executeBatch(statement, true);
        assertArrayEquals(new int[] {1, 0}, first.rowCounts());
        assertArrayEquals(new int[] {0, 1}, second.rowCounts());
    }

    @Test
    void dynamicFailureListDoesNotChangeThe5011Sentence() {
        OptimisticLockException named = OptimisticLockException.batchStatementExecutionFailure(List.of("sql-1"));
        OptimisticLockException plain = OptimisticLockException.batchStatementExecutionFailure();
        assertEquals(plain.getMessage(), named.getMessage());
        assertTrue(named.getMessage().endsWith(SENTENCE));
        assertFalse(named.getMessage().contains(SENTENCE + "."));
        assertFalse(named.getMessage().contains("{0}"));
        assertEquals(List.of("sql-1"), named.getFailedBatchStatements());
        assertEquals(List.of(), plain.getFailedBatchStatements());
    }

    /**
     * The resource is a no-arg 5011 written before failedBatchStatements existed.
     */
    @Test
    void reads5011WrittenBeforeTheStatementList() throws Exception {
        byte[] previous;
        try (InputStream input = BatchRowCountIsolationTest.class.getResourceAsStream("batch-5011-parent.ser")) {
            assertNotNull(input);
            previous = input.readAllBytes();
        }
        OptimisticLockException restored;
        try (ObjectInputStream objects = new ObjectInputStream(new ByteArrayInputStream(previous))) {
            restored = (OptimisticLockException) objects.readObject();
        }
        OptimisticLockException fresh = OptimisticLockException.batchStatementExecutionFailure();
        assertEquals(OptimisticLockException.STATEMENT_NOT_EXECUTED_IN_BATCH, restored.getErrorCode());
        assertEquals(fresh.getMessage(), restored.getMessage());
        assertTrue(restored.getMessage().endsWith(SENTENCE));
        assertEquals(List.of(), restored.getFailedBatchStatements());
    }

    @Test
    void batchWriterIdentifiersStayAtTheMasterValues() {
        assertEquals(2918544106112608286L,
                ObjectStreamClass.lookup(ParameterizedSQLBatchWritingMechanism.class).getSerialVersionUID());
        assertEquals(-998960539060960289L,
                ObjectStreamClass.lookup(DynamicSQLBatchWritingMechanism.class).getSerialVersionUID());
    }

    @Test
    void successNoInfoIsNotNamedWhenAnotherCountFails() throws Exception {
        int[] mixed = {Statement.SUCCESS_NO_INFO, 0};
        assertEquals(List.of("sql-1"), DynamicSQLBatchWritingMechanism.failedSqlStrings(
                mixed, List.of("sql-0", "sql-1")));
        DatabasePlatform platform = new DatabasePlatform();
        DatabasePlatform.BatchResult result = platform.executeBatch(countingStatement(mixed, null), true);
        assertEquals(-1, result.returnedCount());
        assertArrayEquals(mixed, result.rowCounts());
    }

    @Test
    void hanaSumTreatsSuccessNoInfoAsOneWithoutRewritingTheArray() throws Exception {
        int[] counts = {-2, 1};
        HANAPlatform platform = new HANAPlatform();
        DatabasePlatform.BatchResult result = platform.executeBatch(countingStatement(counts, null), true);
        assertEquals(2, result.returnedCount());
        assertArrayEquals(new int[] {-2, 1}, result.rowCounts());
        assertEquals(List.of(List.of("row-0")), ParameterizedSQLBatchWritingMechanism.failedParameterLists(
                result.rowCounts(), List.of(List.of("row-0"), List.of("row-1"))));

        int[] coerced = {-2, 2};
        DatabasePlatform.BatchResult summed = platform.executeBatch(countingStatement(coerced, null), true);
        assertEquals(3, summed.returnedCount());
        assertArrayEquals(new int[] {-2, 2}, summed.rowCounts());
    }

    private static Statement countingStatement(int[] rowCounts, CyclicBarrier barrier) {
        return (Statement) Proxy.newProxyInstance(BatchRowCountIsolationTest.class.getClassLoader(),
                new Class<?>[] {Statement.class}, (proxy, method, args) -> {
                    if ("executeBatch".equals(method.getName()) && method.getParameterCount() == 0) {
                        if (barrier != null) {
                            barrier.await(5, TimeUnit.SECONDS);
                        }
                        return rowCounts;
                    }
                    if ("getUpdateCount".equals(method.getName())) {
                        return -1;
                    }
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) {
                        return false;
                    }
                    if (type == int.class) {
                        return 0;
                    }
                    if (type == long.class) {
                        return 0L;
                    }
                    return null;
                });
    }

    private static void stop(ExecutorService executor) {
        executor.shutdownNow();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                throw new AssertionError("batch threads did not stop");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted while stopping batch threads", interrupted);
        }
    }
}
