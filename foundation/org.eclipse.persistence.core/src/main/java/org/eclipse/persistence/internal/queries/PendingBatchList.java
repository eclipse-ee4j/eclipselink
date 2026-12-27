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
//       - 2885: keep the result of a batch fetch query a collection for session event listeners
package org.eclipse.persistence.internal.queries;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Vector;

import org.eclipse.persistence.indirection.IndirectList;
import org.eclipse.persistence.indirection.ValueHolder;

/**
 * INTERNAL:
 * Result of a batch fetch query whose objects have not been built yet, see {@link PendingBatchResult}.
 * <p>
 * The result of a query is passed to {@link org.eclipse.persistence.sessions.SessionEventListener#postExecuteQuery},
 * which expects a collection of objects. This list knows its size, but only builds the objects when a listener
 * accesses them. If none does, the mapping builds them when a source object asks for its targets. A listener
 * that reads the list later gets the objects built until then, see {@link PendingBatchResult#getObjects()}.
 * <p>
 * A listener that reads the objects of every batch makes the whole batch being built at once again, including
 * its recursion if the targets eagerly batch fetch back.
 */
public class PendingBatchList extends IndirectList<Object> {
    private static final long serialVersionUID = 1L;

    private final transient PendingBatchResult pendingResult;

    public PendingBatchList(PendingBatchResult pendingResult) {
        super(0);
        this.pendingResult = pendingResult;
        setValueHolder(new PendingValueHolder(pendingResult));
    }

    public PendingBatchResult getPendingResult() {
        return pendingResult;
    }

    /**
     * Return the number of objects without building them.
     */
    @Override
    public int size() {
        if (isInstantiated()) {
            return super.size();
        }
        // Duplicate rows may have been replaced with null.
        return (int)pendingResult.getRows().stream().filter(Objects::nonNull).count();
    }

    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * The rows, the query and the session are not serializable, only write the objects.
     */
    private Object writeReplace() {
        return new Vector<>(this);
    }

    /**
     * Gets the objects of the pending result when its value is requested.
     */
    private static class PendingValueHolder extends ValueHolder<List<Object>> {
        private static final long serialVersionUID = 1L;

        private transient PendingBatchResult pendingResult;

        PendingValueHolder(PendingBatchResult pendingResult) {
            this.pendingResult = pendingResult;
        }

        @Override
        public boolean isInstantiated() {
            return this.pendingResult == null;
        }

        @Override
        public synchronized List<Object> getValue() {
            if (this.pendingResult != null) {
                Collection<Object> objects = this.pendingResult.getObjects();
                this.value = (objects instanceof Vector) ? (Vector<Object>)objects : new Vector<>(objects);
                this.pendingResult = null;
            }
            return this.value;
        }

        @Override
        public synchronized void setValue(List<Object> value) {
            this.pendingResult = null;
            super.setValue(value);
        }
    }
}
