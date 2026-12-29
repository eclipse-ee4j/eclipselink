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
//     12/29/2026-6.0 Doug Clarke
//       - #3454: one history time per transaction
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.internal.history;

import java.util.HashSet;
import java.util.Set;

/**
 * INTERNAL:
 * The history state of one database transaction: the time used for every
 * history row the transaction writes, and the versions it started.
 * <p>
 * Held by the session that owns the transaction, and discarded when the
 * transaction begins, commits or rolls back.
 */
public class HistoryTransaction {

    /** The transaction's history time, or null until the first history write. */
    private Object time;

    /** True if {@link #time} was read from the database clock. */
    private boolean databaseTime;

    /** Versions (history table and primary key) that this transaction inserted. */
    private Set<VersionKey> startedVersions;

    /** Join and collection history tables that this transaction inserted rows into. */
    private Set<String> startedMappingTables;

    public HistoryTransaction() {
    }

    /**
     * Return the transaction's history time, or null if no history row has been written yet.
     */
    public Object getTime() {
        return time;
    }

    /**
     * Set the transaction's history time, and which clock it was read from.
     */
    public void setTime(Object time, boolean databaseTime) {
        this.time = time;
        this.databaseTime = databaseTime;
    }

    /**
     * Return true if the time was read from the database clock.
     */
    public boolean isDatabaseTime() {
        return databaseTime;
    }

    /**
     * Record that this transaction inserted the version of the row with this primary key in this history table.
     */
    public void addStartedVersion(String historyTable, Object primaryKey) {
        if (startedVersions == null) {
            startedVersions = new HashSet<>();
        }
        startedVersions.add(new VersionKey(historyTable, primaryKey));
    }

    /**
     * Return true if this transaction inserted the open version of this row in this history table.
     */
    public boolean isStartedVersion(String historyTable, Object primaryKey) {
        return (startedVersions != null) && startedVersions.contains(new VersionKey(historyTable, primaryKey));
    }

    /**
     * Record that the version of this row in this history table is gone (it was removed).
     */
    public void removeStartedVersion(String historyTable, Object primaryKey) {
        if (startedVersions != null) {
            startedVersions.remove(new VersionKey(historyTable, primaryKey));
        }
    }

    /**
     * Record that this transaction inserted a row into this join or collection history table.
     */
    public void addStartedMappingTable(String historyTable) {
        if (startedMappingTables == null) {
            startedMappingTables = new HashSet<>();
        }
        startedMappingTables.add(historyTable);
    }

    /**
     * Return true if this transaction inserted a row into this join or collection history table.
     */
    public boolean hasStartedMappingTable(String historyTable) {
        return (startedMappingTables != null) && startedMappingTables.contains(historyTable);
    }

    private record VersionKey(String historyTable, Object primaryKey) {
    }
}
