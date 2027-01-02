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
//     12/30/2026-6.0 Doug Clarke
//       - #3454: closed join and collection rows tracked per owner
//       - bulk queries write history (#3596)
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.internal.history;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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

    /** Join and collection table rows (history table and the row's values) that this transaction inserted. */
    private Set<MappingRowKey> startedMappingRows;

    /** Rows of history tables whose open version this transaction ended. */
    private Set<VersionKey> closedVersions;

    /** Rows of join and collection history tables whose open version this transaction ended. */
    private Set<MappingRowKey> closedMappingRows;

    /**
     * Owners (history table and the source key values) of join and collection table rows whose open versions
     * this transaction ended without naming them, with a delete of all the rows of a source object.
     */
    private Set<MappingRowKey> closedMappingOwners;

    /** History tables in which this transaction ended open versions of rows it does not name. */
    private Set<String> closedTables;

    /** History tables whose source tables a bulk update of this transaction changed. */
    private Set<String> bulkUpdatedTables;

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

    /**
     * Record that this transaction inserted this row, given by the values that identify it,
     * into this join or collection history table.
     */
    public void addStartedMappingRow(String historyTable, List<Object> values) {
        addStartedMappingTable(historyTable);
        if (startedMappingRows == null) {
            startedMappingRows = new HashSet<>();
        }
        startedMappingRows.add(new MappingRowKey(historyTable, values));
    }

    /**
     * Forget that this transaction inserted this row, and return true if it did.
     */
    public boolean removeStartedMappingRow(String historyTable, List<Object> values) {
        return (startedMappingRows != null) && startedMappingRows.remove(new MappingRowKey(historyTable, values));
    }

    /**
     * Record that this transaction ended, or tried to end, the open version of the row with this primary key
     * in this history table, for example by deleting the row.
     */
    public void addClosedVersion(String historyTable, Object primaryKey) {
        if (closedVersions == null) {
            closedVersions = new HashSet<>();
        }
        closedVersions.add(new VersionKey(historyTable, primaryKey));
    }

    /**
     * Return true if this transaction ended the open version of this row in this history table,
     * or ended open versions in the whole table.
     */
    public boolean isClosedVersion(String historyTable, Object primaryKey) {
        return isClosedTable(historyTable)
                || ((closedVersions != null) && closedVersions.contains(new VersionKey(historyTable, primaryKey)));
    }

    /**
     * Record that this transaction ended the open version of this row, given by the values that identify it,
     * in this join or collection history table.
     */
    public void addClosedMappingRow(String historyTable, List<Object> values) {
        if (closedMappingRows == null) {
            closedMappingRows = new HashSet<>();
        }
        closedMappingRows.add(new MappingRowKey(historyTable, values));
    }

    /**
     * Return true if this transaction ended the open version of this row in this join or collection
     * history table, given by the values that identify it, or ended the open versions of all the rows of
     * its owner, given by the first {@code ownerSize} of those values, or of rows it cannot name in that table.
     */
    public boolean isClosedMappingRow(String historyTable, List<Object> values, int ownerSize) {
        return isClosedTable(historyTable)
                || ((closedMappingRows != null) && closedMappingRows.contains(new MappingRowKey(historyTable, values)))
                || isClosedMappingOwner(historyTable, values.subList(0, ownerSize));
    }

    /**
     * Record that this transaction ended the open versions of all the rows of one owner, given by its
     * source key values, in this join or collection history table.
     */
    public void addClosedMappingOwner(String historyTable, List<Object> ownerValues) {
        if (closedMappingOwners == null) {
            closedMappingOwners = new HashSet<>();
        }
        closedMappingOwners.add(new MappingRowKey(historyTable, new ArrayList<>(ownerValues)));
    }

    /**
     * Return true if this transaction ended the open versions of all the rows of this owner, given by its
     * source key values, in this join or collection history table.
     */
    public boolean isClosedMappingOwner(String historyTable, List<Object> ownerValues) {
        return (closedMappingOwners != null)
                && closedMappingOwners.contains(new MappingRowKey(historyTable, new ArrayList<>(ownerValues)));
    }

    /**
     * Record that this transaction ended open versions of rows of this history table that it does not
     * name one by one, for example with a delete of all rows of a source object.
     */
    public void addClosedTable(String historyTable) {
        if (closedTables == null) {
            closedTables = new HashSet<>();
        }
        closedTables.add(historyTable);
    }

    private boolean isClosedTable(String historyTable) {
        return (closedTables != null) && closedTables.contains(historyTable);
    }

    /**
     * Record that a bulk update of this transaction changed rows of the source table of this history table.
     */
    public void addBulkUpdatedTable(String historyTable) {
        if (bulkUpdatedTables == null) {
            bulkUpdatedTables = new HashSet<>();
        }
        bulkUpdatedTables.add(historyTable);
    }

    /**
     * Return true if a bulk update of this transaction changed rows of the source table of this history table,
     * so an object's state may not be the row's.
     */
    public boolean isBulkUpdatedTable(String historyTable) {
        return (bulkUpdatedTables != null) && bulkUpdatedTables.contains(historyTable);
    }

    private record VersionKey(String historyTable, Object primaryKey) {
    }

    private record MappingRowKey(String historyTable, List<Object> values) {
    }
}
