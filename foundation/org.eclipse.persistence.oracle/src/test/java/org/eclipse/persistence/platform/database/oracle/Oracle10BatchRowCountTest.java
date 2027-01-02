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
package org.eclipse.persistence.platform.database.oracle;

import java.lang.reflect.Proxy;
import java.sql.Statement;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class Oracle10BatchRowCountTest {

    @Test
    void concurrentNonNativeBatchesKeepTheirOwnCounts() throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        Statement statementA = countingStatement(new int[] {1, 0}, barrier);
        Statement statementB = countingStatement(new int[] {0, 1}, barrier);
        Oracle10Platform platform = new Oracle10Platform();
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
        } finally {
            stop(executor);
        }
    }

    @Test
    void nativeBatchWritingUsesTheDriverArrayWhenTheStatementIsNotPrepared() throws Exception {
        Oracle10Platform platform = new Oracle10Platform();
        platform.setUsesNativeBatchWriting(true);
        int[] counts = {2, 1};
        DatabasePlatform.BatchResult result = platform.executeBatch(countingStatement(counts, null), false);
        assertEquals(-1, result.returnedCount());
        assertArrayEquals(new int[] {2, 1}, result.rowCounts());
    }

    private static Statement countingStatement(int[] rowCounts, CyclicBarrier barrier) {
        return (Statement) Proxy.newProxyInstance(Oracle10BatchRowCountTest.class.getClassLoader(),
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
