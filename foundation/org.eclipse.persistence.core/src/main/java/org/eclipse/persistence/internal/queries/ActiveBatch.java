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
//       - 2885: build batch fetched objects on demand only if an enclosing batch selected them already
package org.eclipse.persistence.internal.queries;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.function.Function;

import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.eclipse.persistence.queries.ReadQuery;

/**
 * INTERNAL:
 * A batch of an eager relationship the current thread is getting a result from.
 * <p>
 * If a relationship is eagerly batch fetched in both directions, building the objects of a batch fetches a nested
 * batch of the same mapping, for source objects the enclosing batch has selected the targets of already. Building
 * all of these at once again recurses once per object. They are only built on demand (see {@link PendingBatchResult}),
 * so the recursion depth stays constant, and the enclosing batch builds what is left.
 * <p>
 * This must not be done any later, and not for any other source object: an outdated row would put an object that was
 * changed or deleted in the meantime back into the cache.
 */
public final class ActiveBatch {
    /** The innermost batch of each mapping. */
    private static final ThreadLocal<Map<ForeignReferenceMapping, ActiveBatch>> CURRENT = ThreadLocal.withInitial(IdentityHashMap::new);

    private final ForeignReferenceMapping mapping;
    /** Its monitor guards the results of the batch. */
    private final ReadQuery batchQuery;
    /** Returns the key of the source object of a row. */
    private final Function<AbstractRecord, Object> sourceKeyExtractor;
    /** The enclosing batch of the same mapping. */
    private final ActiveBatch enclosing;
    /** The keys of the source objects this batch builds the targets of, without those of an enclosing batch. */
    private final Set<Object> sourceKeys = new HashSet<>();
    /** Builds the results of nested batches for the source objects of this one. */
    private final Queue<Runnable> pendingResults = new ArrayDeque<>();
    /** The results of the query being executed that listeners may read. */
    private final List<PendingBatchResult> executingResults = new ArrayList<>(1);

    private ActiveBatch(ForeignReferenceMapping mapping, ReadQuery batchQuery, Function<AbstractRecord, Object> sourceKeyExtractor, ActiveBatch enclosing) {
        this.mapping = mapping;
        this.batchQuery = batchQuery;
        this.sourceKeyExtractor = sourceKeyExtractor;
        this.enclosing = enclosing;
    }

    /**
     * Start getting a result from the batch query, {@link #exit()} must be called when it is done.
     */
    public static ActiveBatch enter(ForeignReferenceMapping mapping, ReadQuery batchQuery, Function<AbstractRecord, Object> sourceKeyExtractor) {
        Map<ForeignReferenceMapping, ActiveBatch> current = CURRENT.get();
        ActiveBatch batch = new ActiveBatch(mapping, batchQuery, sourceKeyExtractor, current.get(mapping));
        current.put(mapping, batch);
        return batch;
    }

    public void exit() {
        Map<ForeignReferenceMapping, ActiveBatch> current = CURRENT.get();
        if (this.enclosing != null) {
            current.put(this.mapping, this.enclosing);
        } else {
            current.remove(this.mapping);
            if (current.isEmpty()) {
                CURRENT.remove();
            }
        }
    }

    /**
     * Return the innermost batch of the mapping on the current thread, null if there is none.
     */
    public static ActiveBatch getCurrent(ForeignReferenceMapping mapping) {
        Map<ForeignReferenceMapping, ActiveBatch> current = CURRENT.get();
        if (current.isEmpty()) {
            CURRENT.remove();
        }
        return current.get(mapping);
    }

    /**
     * The query has selected the rows, but not built their objects yet.
     * Return if an enclosing batch has selected the targets of one of the source objects too.
     */
    public boolean isCoveredByEnclosing(List<AbstractRecord> rows) {
        boolean isCovered = false;
        for (AbstractRecord row : rows) {
            // Duplicate rows may have been replaced with null.
            if (row != null) {
                Object sourceKey = this.sourceKeyExtractor.apply(row);
                if (findEnclosing(sourceKey) != null) {
                    isCovered = true;
                } else {
                    this.sourceKeys.add(sourceKey);
                }
            }
        }
        return isCovered;
    }

    /**
     * Return the enclosing batch that builds the targets of the source object, null if there is none.
     */
    private ActiveBatch findEnclosing(Object sourceKey) {
        for (ActiveBatch batch = this.enclosing; batch != null; batch = batch.enclosing) {
            if (batch.sourceKeys.contains(sourceKey)) {
                return batch;
            }
        }
        return null;
    }

    /**
     * Add a result while the query is executed.
     */
    public void addExecutingResult(PendingBatchResult result) {
        this.executingResults.add(result);
    }

    /**
     * The execution of the query is done, or has failed.
     */
    public void endExecution() {
        this.executingResults.forEach(PendingBatchResult::setIsExecuted);
        this.executingResults.clear();
    }

    /**
     * Build the targets of a source object. This is left to the enclosing batch if it has selected them too.
     */
    public void buildResult(Object sourceKey, Runnable builder) {
        ActiveBatch responsible = findEnclosing(sourceKey);
        if (responsible == null) {
            builder.run();
        } else {
            responsible.pendingResults.add(() -> {
                synchronized (this.batchQuery) {
                    builder.run();
                }
            });
        }
    }

    /**
     * Build what is left of the nested batches. Building the objects may fetch and add further ones.
     */
    public void buildPendingResults() {
        for (Runnable builder = this.pendingResults.poll(); builder != null; builder = this.pendingResults.poll()) {
            builder.run();
        }
    }
}
