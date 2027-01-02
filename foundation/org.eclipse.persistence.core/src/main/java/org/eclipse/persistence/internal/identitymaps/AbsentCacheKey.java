/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     12/31/2026-6.0 Sebastien Tardif
//       - GitHub 3621: NoIdentityMap must not return a null cache key
package org.eclipse.persistence.internal.identitymaps;

import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.queries.ObjectBuildingQuery;
import org.eclipse.persistence.sessions.DataRecord;

/**
 * Null object returned by {@link NoIdentityMap} lookups and {@code put}.
 * One instance is shared by every no-identity map in this class loader.
 * It does not retain a domain object, a row, or a lock.
 */
class AbsentCacheKey extends CacheKey {

    static final AbsentCacheKey INSTANCE = new AbsentCacheKey();

    private AbsentCacheKey() {
        super();
    }

    @Override
    public boolean isUncached() {
        return true;
    }

    @Override
    public boolean equals(Object object) {
        return this == object;
    }

    @Override
    public boolean equals(CacheKey key) {
        return this == key;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(this);
    }

    @Override
    public Object getKey() {
        return null;
    }

    @Override
    public Object getObject() {
        return null;
    }

    @Override
    public IdentityMap getOwningMap() {
        return null;
    }

    @Override
    public long getReadTime() {
        return 0;
    }

    @Override
    public DataRecord getRecord() {
        return null;
    }

    @Override
    public Object getWrapper() {
        return null;
    }

    @Override
    public Object getWriteLockValue() {
        return null;
    }

    @Override
    public Object getTransactionId() {
        return null;
    }

    @Override
    public boolean isIsolated() {
        return true;
    }

    @Override
    public boolean hasProtectedForeignKeys() {
        return false;
    }

    @Override
    public AbstractRecord getProtectedForeignKeys() {
        return null;
    }

    @Override
    public Thread getActiveThread() {
        return null;
    }

    @Override
    public void acquire() {
    }

    @Override
    public void acquire(boolean forMerge) {
    }

    @Override
    public boolean acquireNoWait() {
        return true;
    }

    @Override
    public boolean acquireNoWait(boolean forMerge) {
        return true;
    }

    @Override
    public boolean acquireIfUnownedNoWait() {
        return true;
    }

    @Override
    public boolean acquireWithWait(boolean forMerge, int wait) {
        return true;
    }

    @Override
    public void acquireDeferredLock() {
    }

    @Override
    public void acquireLock(ObjectBuildingQuery query) {
    }

    @Override
    public void checkReadLock() {
    }

    @Override
    public void checkDeferredLock() {
    }

    @Override
    public void acquireReadLock() {
    }

    @Override
    public boolean acquireReadLockNoWait() {
        return true;
    }

    @Override
    public void release() {
    }

    @Override
    public void releaseDeferredLock() {
    }

    @Override
    public void releaseReadLock() {
    }

    @Override
    public void setObject(Object object) {
    }

    @Override
    public void setRecord(DataRecord newDataRecord) {
    }

    @Override
    public void setWrapper(Object wrapper) {
    }

    @Override
    public void setProtectedForeignKeys(AbstractRecord protectedForeignKeys) {
    }

    @Override
    public void setWriteLockValue(Object writeLockValue) {
    }

    @Override
    public void setTransactionId(Object transactionId) {
    }

    @Override
    public void setReadTime(long readTime) {
    }

    @Override
    public void setInvalidationState(int invalidationState) {
    }

    @Override
    public void setLastUpdatedQueryId(long id) {
    }

    @Override
    public void setKey(Object key) {
    }

    @Override
    public void setOwningMap(IdentityMap map) {
    }

    @Override
    public void setIsolated(boolean isIsolated) {
    }

    @Override
    public void setIsWrapper(boolean isWrapper) {
    }
}
