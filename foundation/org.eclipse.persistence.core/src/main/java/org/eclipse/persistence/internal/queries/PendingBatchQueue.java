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

// Contributors:
//     12/27/2026 - Andreas Lemmer
//       - 2885: build the pending objects of a batch before they are outdated
package org.eclipse.persistence.internal.queries;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Queue;

import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.eclipse.persistence.queries.ReadQuery;

/**
 * INTERNAL:
 * The nested batches of a mapping on the current thread that still have a {@link PendingBatchResult} to build.
 * <p>
 * If a relationship is eagerly batch fetched in both directions, building the objects of a batch fetches further
 * batches of the same mapping. Building all objects of those at once as well would recurse once per object. They only
 * build what is asked for, so the recursion depth stays constant.
 * <p>
 * The outermost batch of a mapping builds all its objects at once, and then what is left of the nested ones. This must
 * not be done any later: an outdated row would put an object that was changed or deleted in the meantime back into the
 * cache.
 */
public final class PendingBatchQueue {
    /** The queues of the mappings the current thread is getting a batch result for. */
    private static final ThreadLocal<Map<ForeignReferenceMapping, PendingBatchQueue>> QUEUES = new ThreadLocal<>();

    private final ForeignReferenceMapping mapping;
    private final Queue<Runnable> pendingBatches = new ArrayDeque<>();
    /** The batch queries the current thread is getting a result from, the innermost one first. */
    private final Deque<ReadQuery> batchQueries = new ArrayDeque<>();

    private PendingBatchQueue(ForeignReferenceMapping mapping) {
        this.mapping = mapping;
    }

    /**
     * Start getting a result from the batch query, {@link #exit()} must be called when it is done.
     */
    public static PendingBatchQueue enter(ForeignReferenceMapping mapping, ReadQuery batchQuery) {
        Map<ForeignReferenceMapping, PendingBatchQueue> queues = QUEUES.get();
        if (queues == null) {
            queues = new IdentityHashMap<>();
            QUEUES.set(queues);
        }
        PendingBatchQueue queue = queues.computeIfAbsent(mapping, PendingBatchQueue::new);
        queue.batchQueries.push(batchQuery);
        return queue;
    }

    /**
     * Return the queue if the current batch of the mapping is nested in another one, otherwise null.
     */
    public static PendingBatchQueue getNested(ForeignReferenceMapping mapping) {
        Map<ForeignReferenceMapping, PendingBatchQueue> queues = QUEUES.get();
        PendingBatchQueue queue = (queues == null) ? null : queues.get(mapping);
        return ((queue != null) && (queue.batchQueries.size() > 1)) ? queue : null;
    }

    /**
     * Add the current batch, the builder builds the results nobody asked for until then.
     */
    public void add(Runnable builder) {
        ReadQuery batchQuery = this.batchQueries.element();
        this.pendingBatches.add(() -> {
            // The results of a batch query are guarded by its monitor.
            synchronized (batchQuery) {
                builder.run();
            }
        });
    }

    /**
     * Build the pending results, if this is the outermost batch of the mapping.
     */
    public void buildPendingResults() {
        if (this.batchQueries.size() == 1) {
            // Building the objects may fetch and add further batches.
            for (Runnable builder = this.pendingBatches.poll(); builder != null; builder = this.pendingBatches.poll()) {
                builder.run();
            }
        }
    }

    public void exit() {
        this.batchQueries.pop();
        if (this.batchQueries.isEmpty()) {
            Map<ForeignReferenceMapping, PendingBatchQueue> queues = QUEUES.get();
            queues.remove(this.mapping);
            if (queues.isEmpty()) {
                QUEUES.remove();
            }
        }
    }
}
