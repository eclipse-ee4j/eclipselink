/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.config;

/**
 * Values for
 * {@link PersistenceUnitProperties#PERSISTENCE_CONTEXT_COMMIT_PERSIST_POLICY}.
 * The value is case-insensitive. An empty string selects {@link #DEFAULT}.
 */
public final class CommitPersistPolicy {

    /**
     * Jakarta Persistence flush of a managed entity. Cascade persist can restore
     * a removed target during that commit. A new object without cascade persist
     * is rejected. After the commit, a managed reference to an instance that
     * commit deleted is dropped, and the change-detection backup matches, so a
     * later empty commit does not insert it again.
     * This is the {@code EntityManager} default.
     */
    public static final String Spec = "Spec";

    /**
     * Keep an explicit remove or {@code deleteObject}. Cascade persist does not
     * undelete. A new object without cascade persist is still rejected.
     * A new instance removed before flush is not inserted. After that commit,
     * clear, or the next transaction, the same instance can be persisted again.
     * Flush does not drop the in-memory relationship. A successful commit does,
     * including a reference inside an embeddable, and the change-detection
     * backup matches that managed state.
     * This is the default for a session-acquired repeatable-write unit of work.
     */
    public static final String Explicit = "Explicit";

    /**
     * Native reachability. Related new objects are persisted without
     * {@code CascadeType.PERSIST}. An explicit delete stays deleted.
     * {@code commit-without-persist-rules=true} selects this value.
     */
    public static final String Reachability = "Reachability";

    /**
     * Keep an explicit delete, and fail a reference to a removed entity when
     * the mapping is not cascade persist. Also fail when cascade persist still
     * references a new instance that was removed before flush.
     */
    public static final String Fail = "Fail";

    public static final String DEFAULT = Spec;

    private CommitPersistPolicy() {
    }
}
