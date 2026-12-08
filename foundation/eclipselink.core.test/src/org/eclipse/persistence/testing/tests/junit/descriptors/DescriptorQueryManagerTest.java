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

package org.eclipse.persistence.testing.tests.junit.descriptors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.util.Vector;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.persistence.descriptors.DescriptorQueryManager;
import org.eclipse.persistence.internal.helper.ConcurrentFixedCache;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.junit.Test;

public class DescriptorQueryManagerTest {

    private static final int MAX_ATTEMPTS = 100000;

    @Test
    public void cloneGetsIndependentEmptyCachesWithConfiguredSizes() {
        TestDescriptorQueryManager original = new TestDescriptorQueryManager();
        original.setExpressionQueryCacheMaxSize(7);
        original.setUpdateCallCacheSize(3);
        ReadAllQuery query = new ReadAllQuery();
        original.putCachedExpressionQuery(query);
        Vector<DatabaseField> updateFields = new Vector<>();
        updateFields.add(new DatabaseField("id"));
        original.putCachedUpdateCalls(updateFields, new Vector());

        TestDescriptorQueryManager clone = (TestDescriptorQueryManager) original.clone();

        assertNotSame(original.expressionQueryCache(), clone.expressionQueryCache());
        assertNotSame(original.updateCallCache(), clone.updateCallCache());
        assertEquals(7, clone.getExpressionQueryCacheMaxSize());
        assertEquals(3, clone.getUpdateCallCacheSize());
        assertNull(clone.getCachedExpressionQuery(query));
        assertNull(clone.getCachedUpdateCalls(updateFields));
        assertSame(query, original.getCachedExpressionQuery(query));
        assertNotNull(original.getCachedUpdateCalls(updateFields));
    }

    @Test
    public void concurrentWritesToExpressionQueryCacheDoNotThrowNullPointerException() throws Exception {
        TestDescriptorQueryManager queryManager = new TestDescriptorQueryManager();
        ReadAllQuery query = new ReadAllQuery();
        assertConcurrentCacheAccessDoesNotFail(
                queryManager::dropExpressionQueryCache,
                () -> queryManager.getCachedExpressionQuery(query));
    }

    @Test
    public void concurrentWritesToUpdateCallCacheDoNotThrowNullPointerException() throws Exception {
        TestDescriptorQueryManager queryManager = new TestDescriptorQueryManager();
        Vector<DatabaseField> updateFields = new Vector<>();
        updateFields.add(new DatabaseField("id"));
        assertConcurrentCacheAccessDoesNotFail(
                queryManager::dropUpdateCallCache,
                () -> queryManager.getCachedUpdateCalls(updateFields));
    }

    private void assertConcurrentCacheAccessDoesNotFail(Runnable dropCache, Runnable accessCache) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicBoolean running = new AtomicBoolean(true);
        try {
            Future<?> writer = executor.submit(() -> {
                ready.countDown();
                start.await();
                while (running.get()) {
                    dropCache.run();
                }
                return null;
            });

            Future<?> reader = executor.submit(() -> {
                ready.countDown();
                start.await();
                for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
                    accessCache.run();
                }
                return null;
            });

            ready.await();
            start.countDown();

            try {
                reader.get();
            } catch (ExecutionException exception) {
                throw new AssertionError("Parallel cache writes caused failure", exception.getCause());
            } finally {
                running.set(false);
            }

            writer.get();
        } finally {
            running.set(false);
            start.countDown();
            executor.shutdownNow();
        }
    }

    private static class TestDescriptorQueryManager extends DescriptorQueryManager {

        private void dropExpressionQueryCache() {
            this.cachedExpressionQueries = null;
        }

        private void dropUpdateCallCache() {
            this.cachedUpdateCalls = null;
        }

        private ConcurrentFixedCache expressionQueryCache() {
            return this.cachedExpressionQueries;
        }

        private ConcurrentFixedCache updateCallCache() {
            return this.cachedUpdateCalls;
        }
    }
}
