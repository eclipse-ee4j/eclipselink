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
package org.eclipse.persistence.internal.helper;

import java.util.List;
import java.util.Locale;

import org.eclipse.persistence.internal.helper.type.ReadLockAcquisitionMetadata;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.localization.TraceLocalization;
import org.eclipse.persistence.internal.localization.i18n.TraceLocalizationResource_tlh;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Releasing a cache read lock has to drop that instance. A primary-key compare removes a different key that happens
 * to share the id, and list equality cannot tell the two collections apart.
 */
public class ReadLockManagerReleaseTest {

    /** Long enough that a primary-key compare is the work described for a real id, not an empty string. */
    private static final String SAME_PRIMARY_KEY = "01234567890123456789012345678901234567890123456789";

    private static final String NO_STACK_TRACE = "concurrency_util_read_lock_acquisition_metadata";

    private final ReadLockTestFixture fixture = new ReadLockTestFixture();
    private final boolean stackTraceAllowed = ConcurrencyUtil.SINGLETON.isAllowTakingStackTraceDuringReadLockAcquisition();
    private final Locale defaultLocale = Locale.getDefault();

    @BeforeEach
    public void withoutStackTrace() {
        CountingId.equalsCalls = 0;
        ConcurrencyUtil.SINGLETON.setAllowTakingStackTraceDuringReadLockAcquisition(false);
    }

    @AfterEach
    public void cleanUp() {
        try {
            fixture.cleanUp();
        } finally {
            Locale.setDefault(defaultLocale);
            ConcurrencyUtil.SINGLETON.setAllowTakingStackTraceDuringReadLockAcquisition(stackTraceAllowed);
        }
    }

    /**
     * Oldest of three keys, one primary key. Size and {@code List.equals} stay green on master: both baskets still
     * have two entries, and {@code CacheKey.equals} treats those entries as the same key.
     */
    @Test
    public void releasesTheOldestOfThreeEqualKeysByIdentity() {
        CacheKey oldest = fixture.locked(new CountingId(SAME_PRIMARY_KEY));
        CacheKey middle = fixture.locked(new CountingId(SAME_PRIMARY_KEY));
        CacheKey newest = fixture.locked(new CountingId(SAME_PRIMARY_KEY));

        oldest.releaseReadLock();

        int equalsCalls = CountingId.equalsCalls;
        List<ConcurrencyManager> locks = readLocks();
        List<ReadLockAcquisitionMetadata> rows = metadataForCurrentThread();

        assertEquals(0, equalsCalls, "release compared primary keys");
        assertSame(newest, locks.get(0));
        assertSame(middle, locks.get(1));
        assertSame(newest, cacheKey(rows.get(0)));
        assertSame(middle, cacheKey(rows.get(1)));
        assertNull(findSame(locks, oldest));
        assertEquals(0, oldest.getNumberOfReaders());
    }

    /** Same remove as the three-key case, with the stack trace off and then on. The locale is put back afterwards. */
    @Test
    public void releasesTheOlderKeyWhenTracingIsOffAndOn() {
        CacheKey older = fixture.locked(new CountingId(SAME_PRIMARY_KEY));
        CacheKey newer = fixture.locked(new CountingId(SAME_PRIMARY_KEY));
        older.releaseReadLock();

        int equalsCalls = CountingId.equalsCalls;
        assertEquals(0, equalsCalls, "release compared primary keys");
        assertSame(newer, readLocks().get(0));

        Locale.setDefault(Locale.forLanguageTag("tlh"));
        ReadLockAcquisitionMetadata surviving = metadataForCurrentThread().get(0);
        assertSame(newer, cacheKey(surviving));
        assertEquals(TraceLocalizationResource_tlh.NO_STACK_TRACE, surviving.getCurrentThreadStackTraceInformation());
        Locale.setDefault(defaultLocale);

        ConcurrencyUtil.SINGLETON.setAllowTakingStackTraceDuringReadLockAcquisition(true);
        CountingId.equalsCalls = 0;
        CacheKey olderWithStack = fixture.locked(new CountingId(SAME_PRIMARY_KEY));
        CacheKey newerWithStack = fixture.locked(new CountingId(SAME_PRIMARY_KEY));
        olderWithStack.releaseReadLock();

        int stackEqualsCalls = CountingId.equalsCalls;
        List<ConcurrencyManager> locks = readLocks();
        String stack = metadataForCurrentThread().get(0).getCurrentThreadStackTraceInformation();

        assertEquals(0, stackEqualsCalls, "release compared primary keys");
        assertSame(newerWithStack, locks.get(0));
        assertSame(newer, locks.get(1));
        assertTrue(stack.contains("releasesTheOlderKeyWhenTracingIsOffAndOn"), stack);
        assertNotEquals(TraceLocalization.buildMessage(NO_STACK_TRACE), stack);
        assertEquals(0, older.getNumberOfReaders());
        assertEquals(0, olderWithStack.getNumberOfReaders());
    }

    @Test
    public void oneReleaseDropsOnlyTheNewestAcquisitionOfTheSameKey() {
        CacheKey key = fixture.locked("same-instance");
        key.acquireReadLock();

        key.releaseReadLock();

        List<ConcurrencyManager> locks = readLocks();
        List<ReadLockAcquisitionMetadata> rows = metadataForCurrentThread();
        assertEquals(1, key.getNumberOfReaders());
        assertEquals(1, locks.size());
        assertEquals(1, rows.size());
        assertSame(key, locks.get(0));
        assertSame(key, cacheKey(rows.get(0)));
    }

    /**
     * A key this thread never acquired records problem 03 and leaves the keys already held. The clone keeps that
     * problem list and those keys when the source later records another problem and releases one key.
     */
    @Test
    public void cloneCopiesTheProblemListAndKeepsReleasedKeys() {
        CacheKey older = fixture.locked(new CountingId(SAME_PRIMARY_KEY));
        CacheKey newer = fixture.locked(new CountingId(SAME_PRIMARY_KEY));
        CacheKey neverAcquired = new CacheKey(new CountingId(SAME_PRIMARY_KEY));
        ReadLockManager source = ConcurrencyManager.getReadLockManager(Thread.currentThread());

        source.removeReadLock(neverAcquired);

        List<ConcurrencyManager> locks = source.getReadLocks();
        assertSame(older, findSame(locks, older));
        assertSame(newer, findSame(locks, newer));

        ReadLockManager cloned = source.clone();
        source.addRemoveReadLockProblemsDetected("later");
        newer.releaseReadLock();

        assertEquals(1, cloned.getRemoveReadLockProblemsDetected().size());
        assertEquals(2, source.getRemoveReadLockProblemsDetected().size());
        List<ConcurrencyManager> clonedLocks = cloned.getReadLocks();
        assertSame(newer, clonedLocks.get(0));
        assertSame(older, clonedLocks.get(1));
    }

    private static List<ConcurrencyManager> readLocks() {
        return ConcurrencyManager.getReadLockManager(Thread.currentThread()).getReadLocks();
    }

    private static List<ReadLockAcquisitionMetadata> metadataForCurrentThread() {
        return ConcurrencyManager.getReadLockManager(Thread.currentThread())
                .getMapThreadToReadLockAcquisitionMetadata()
                .get(Thread.currentThread().getId());
    }

    private static ConcurrencyManager cacheKey(ReadLockAcquisitionMetadata metadata) {
        return metadata.getCacheKeyWhoseNumberOfReadersThreadIsIncrementing();
    }

    /** Identity scan. {@code List.contains} would call {@code CacheKey.equals}. */
    private static ConcurrencyManager findSame(List<ConcurrencyManager> locks, CacheKey key) {
        for (ConcurrencyManager lock : locks) {
            if (lock == key) {
                return lock;
            }
        }
        return null;
    }

    /**
     * Counts content compares. Identity returns first so a compare of a key with itself does not move the counter.
     * Each cache key needs its own instance: one shared instance never reaches {@code value.equals}.
     */
    private static final class CountingId {
        private final String value;
        private static int equalsCalls;

        private CountingId(String value) {
            this.value = value;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            equalsCalls++;
            return other instanceof CountingId id && value.equals(id.value);
        }

        @Override
        public int hashCode() {
            return value.hashCode();
        }
    }
}
